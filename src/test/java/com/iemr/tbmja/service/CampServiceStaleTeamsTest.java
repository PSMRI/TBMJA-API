package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/**
 * GET /api/camps sync summary: staleTeams / staleTeamIds count the distinct camp teams (vans) with a STALE camp,
 * i.e. a held camp whose team has not synced since the camp's last day.
 */
class CampServiceStaleTeamsTest {

    private final FakeDb fake = new FakeDb();

    private static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-09-01";
        f.to = "2026-11-30";
        return f;
    }

    /** Two conducted camps (vans 12 and 13, last day 2026-10-05); each van last synced at the given time. */
    private void campsWithLastSync(String van12At, String van13At) {
        fake.rows = sql -> {
            if (sql.contains("tbmja_fact_van_sync")) {
                return List.of(new AnyRow("van", 12, "at", van12At), new AnyRow("van", 13, "at", van13At));
            }
            if (sql.contains("tbmja_agg_camp_day")) {
                return List.of(camp(12, 4021), camp(12, 4022), camp(13, 4023));
            }
            return List.of(AnyRow.forSql(sql));
        };
    }

    private static AnyRow camp(int van, int village) {
        return new AnyRow("van", van, "state", 5, "district", 151, "tu", 1352, "facility", 88,
                "village", village, "firstDay", "2026-10-01", "lastDay", "2026-10-05", "days", 3, "people", 10,
                "syncedAt", "2026-10-05 10:00:00");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> syncSummary() {
        CampService c = new CampService(fake.db, fake.geo(), FakeDb.cache(),
                new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr", fake.reporting()), fake.reporting());
        return (Map<String, Object>) c.campList(dated()).get("sync");
    }

    @Test
    void aTeamThatHasNotSyncedSinceItsCampEndedIsCountedOnce() {
        // van 12 last synced before its camps ended (two STALE camps), van 13 after (OK)
        campsWithLastSync("2026-10-02 08:00:00", "2026-10-20 08:00:00");
        Map<String, Object> s = syncSummary();
        assertEquals(2L, s.get("staleCamps"));
        assertEquals(1, s.get("staleTeams"));
        assertEquals(List.of(12), s.get("staleTeamIds"));
    }

    @Test
    void noStaleCampMeansNoStaleTeam() {
        campsWithLastSync("2026-10-20 08:00:00", "2026-10-21 08:00:00");
        Map<String, Object> s = syncSummary();
        assertEquals(0L, s.get("staleCamps"));
        assertEquals(0, s.get("staleTeams"));
        assertEquals(List.of(), s.get("staleTeamIds"));
    }
}
