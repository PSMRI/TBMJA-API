package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/**
 * Ongoing / conducted is decided on the last day the data holds: db_reporting is refreshed nightly, so a camp whose
 * team was in the field on the day before the last refresh is ongoing, though today's visits are not in it yet.
 */
class CampStatusDayTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 15, 0);

    private final FakeDb fake = new FakeDb();

    private CampService camps(Reporting r) {
        return new CampService(fake.db, fake.geo(), FakeDb.cache(), new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr"),
                () -> NOW, r);
    }

    private static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-11-01";
        f.to = "2026-12-10";
        return f;
    }

    /** One camp of van 12 in village 4021 whose last visit day is {@code lastDay}. */
    private void campEndingOn(String lastDay) {
        fake.rows = sql -> sql.contains("tbmja_agg_camp_day")
                ? List.of(new AnyRow("van", 12, "state", 5, "district", 151, "tu", 1352, "facility", 88, "village", 4021,
                        "firstDay", "2026-12-01", "lastDay", lastDay, "days", 3, "people", 10, "syncedAt", lastDay + " 20:00:00"))
                : List.of(AnyRow.forSql(sql));
    }

    private CampStatus statusOf(String lastDay, Reporting r) {
        campEndingOn(lastDay);
        List<CampService.CampView> views = camps(r).campViews(dated());
        assertEquals(1, views.size());
        return views.get(0).status();
    }

    @Test
    void theStatusDayIsTheDayBeforeTheLastRefresh() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        assertEquals(LocalDate.of(2026, 12, 9), camps(fake.reporting()).statusDay());
    }

    @Test
    void aTeamInTheFieldOnTheLastDataDayIsOngoing() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        // today is 10 Dec, but the data ends on 9 Dec: the camp's last visit on 9 Dec is ongoing, not conducted
        assertEquals(CampStatus.ONGOING, statusOf("2026-12-09", fake.reporting()));
        assertEquals(CampStatus.CONDUCTED, statusOf("2026-12-08", fake.reporting()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theCampListCountsItAsOngoing() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        campEndingOn("2026-12-09");
        Map<String, Object> summary = (Map<String, Object>) camps(fake.reporting()).campList(dated()).get("summary");
        assertEquals(1L, summary.get("ongoing"));
        assertEquals(0L, summary.get("conducted"));
    }

    @Test
    void theLiveTablesUseToday() {
        assertEquals(NOW.toLocalDate(), camps(Reporting.off()).statusDay());
    }

    @Test
    void theStatusDayIsNeverAfterToday() {
        fake.reportingAsOf = "2026-12-20 02:00:00";
        assertEquals(NOW.toLocalDate(), camps(fake.reporting()).statusDay());
    }

    @Test
    void noRefreshYetUsesToday() {
        fake.reportingAsOf = null;
        assertEquals(NOW.toLocalDate(), camps(fake.reporting()).statusDay());
    }
}
