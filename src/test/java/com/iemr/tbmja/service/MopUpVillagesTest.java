package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.disease.DiseaseProgram;
import com.iemr.tbmja.disease.tb.TbIndicatorService;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/**
 * GET /api/camps mopUpVillages: the finished camp villages (a camp in the period, no ongoing camp) whose coverage is
 * below the threshold, lowest first, and summary.mopUp is the list's size.
 */
class MopUpVillagesTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 15, 0);

    private final FakeDb fake = new FakeDb();

    private static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-11-01";
        f.to = "2026-12-10";
        return f;
    }

    /** Village breakdown rows: 4021 50%, 4022 90%, 4023 20%, 4024 nobody registered (coverage null). */
    private void villageBreakdown() {
        fake.rows = sql -> {
            if (sql.contains("COUNT(*) enumerated") || sql.contains("SUM(x.enumerated) enumerated")) {
                return List.of(area(4021, 100, 50), area(4022, 100, 90), area(4023, 100, 20), area(4024, 0, 0));
            }
            if (sql.contains("m_nikshay_village") && sql.contains("name")) {
                return List.of(new AnyRow("id", 4021, "name", "Kothrud"), new AnyRow("id", 4022, "name", "Baner"),
                        new AnyRow("id", 4023, "name", "Aundh"), new AnyRow("id", 4024, "name", "Pashan"));
            }
            return List.of(AnyRow.forSql(sql));
        };
    }

    private static AnyRow area(int id, long enumerated, long screened) {
        return new AnyRow("id", id, "enumerated", enumerated, "screened", screened, "presumptive", 0, "detected", 0,
                "treated", 0, "cxrDone", 0, "abnormalCxr", 0, "sputum", 0, "naatTested", 0);
    }

    private TbIndicatorService indicators() {
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
    }

    // ------------------------------------------------------------------ the list

    @Test
    void theListHasTheVillagesBelowTheThresholdLowestFirst() {
        villageBreakdown();
        List<Map<String, Object>> list = indicators().mopUpVillageList(dated(), Set.of(4021, 4022, 4023, 4024, 9999), 85);
        assertEquals(2, list.size());
        assertEquals(4023, list.get(0).get("villageId"));
        assertEquals("Aundh", list.get(0).get("villageName"));
        assertEquals(20.0, ((Number) list.get(0).get("coverage")).doubleValue());
        assertEquals(100L, list.get(0).get("enumerated"));
        assertEquals(20L, list.get(0).get("screened"));
        assertEquals(4021, list.get(1).get("villageId"));
        // the count is the list's size
        assertEquals(2L, indicators().mopUpVillages(dated(), Set.of(4021, 4022, 4023, 4024, 9999), 85));
    }

    @Test
    void onlyTheCampVillagesPassedInAreListed() {
        villageBreakdown();
        List<Map<String, Object>> list = indicators().mopUpVillageList(dated(), Set.of(4021), 85);
        assertEquals(1, list.size());
        assertEquals(4021, list.get(0).get("villageId"));
        assertTrue(indicators().mopUpVillageList(dated(), Set.of(), 85).isEmpty());
        assertTrue(indicators().mopUpVillageList(dated(), null, 85).isEmpty());
    }

    @Test
    void aProgrammeWithoutCoverageHasNoList() {
        DiseaseProgram p = mock(DiseaseProgram.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        assertNull(p.mopUpVillageList(new Filters(), Set.of(1), 85));
    }

    // ------------------------------------------------------------------ /api/camps

    /** Camps of van 12: village 4021 finished (last visit 1 Dec), village 4022 ongoing (last visit on the data day). */
    private void oneFinishedAndOneOngoingCamp() {
        fake.reportingAsOf = "2026-12-10 02:00:00";   // last data day 9 Dec
        fake.rows = sql -> sql.contains("tbmja_agg_camp_day")
                ? List.of(camp(4021, "2026-12-01"), camp(4022, "2026-12-09"))
                : List.of(AnyRow.forSql(sql));
    }

    private static AnyRow camp(int village, String lastDay) {
        return new AnyRow("van", 12, "state", 5, "district", 151, "tu", 1352, "facility", 88, "village", village,
                "firstDay", "2026-11-28", "lastDay", lastDay, "days", 3, "people", 10, "syncedAt", lastDay + " 20:00:00");
    }

    private CampService camps() {
        return new CampService(fake.db, fake.geo(), FakeDb.cache(), new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr"),
                () -> NOW, fake.reporting());
    }

    @Test
    @SuppressWarnings("unchecked")
    void campsSendTheListAndACountThatMatchesIt() {
        oneFinishedAndOneOngoingCamp();
        List<Set<Integer>> asked = new ArrayList<>();
        Map<String, Object> body = camps().campList(dated(), (v, t) -> 99L, (v, t) -> {
            asked.add(new LinkedHashSet<>(v));
            return List.of(Map.<String, Object>of("villageId", 4021, "coverage", 40.0));
        }, 85);
        // the ongoing camp's village is not a mop-up candidate yet
        assertEquals(List.of(Set.of(4021)), asked);
        List<Map<String, Object>> list = (List<Map<String, Object>>) body.get("mopUpVillages");
        assertEquals(1, list.size());
        Map<String, Object> summary = (Map<String, Object>) body.get("summary");
        assertEquals(1L, summary.get("mopUp"));   // the list's size, not the count function's 99
        assertEquals(85, summary.get("mopUpThreshold"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void withoutAListFunctionTheCountStaysAndTheListIsNull() {
        oneFinishedAndOneOngoingCamp();
        List<Set<Integer>> asked = new ArrayList<>();
        Map<String, Object> body = camps().campList(dated(), (v, t) -> {
            asked.add(new LinkedHashSet<>(v));
            return 3L;
        }, 85);
        assertEquals(List.of(Set.of(4021)), asked);
        assertNull(body.get("mopUpVillages"));
        assertEquals(3L, ((Map<String, Object>) body.get("summary")).get("mopUp"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void noMopUpFunctionsMeansUnknown() {
        oneFinishedAndOneOngoingCamp();
        Map<String, Object> body = camps().campList(dated());
        assertNull(body.get("mopUpVillages"));
        Map<String, Object> summary = (Map<String, Object>) body.get("summary");
        assertNull(summary.get("mopUp"));
        assertNull(summary.get("mopUpThreshold"));
        assertFalse(summary.containsKey("mopUpVillages"));
    }
}
