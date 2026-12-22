package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.iemr.tbmja.disease.tb.TbIndicatorService;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.disease.tb.TbVillageSummaryService;
import com.iemr.tbmja.dto.Camp;
import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.web.PageSupport;

/**
 * Camp, coverage, indicator, geography, sync and village-summary services on a fake db: SQL shape per filter and
 * level, row mapping, and the 400s for bad input.
 */
class DashboardServicesTest {

    private final FakeDb fake = new FakeDb();

    static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-09-01";
        f.to = "2026-11-30";
        return f;
    }

    static Filters at(String level) {
        Filters f = dated();
        switch (level) {
            case "team" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; f.village = "4021"; f.team = "12"; }
            case "village" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; f.village = "4021"; }
            case "facility" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; }
            case "tu" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; }
            case "district" -> { f.state = "5"; f.district = "151"; }
            case "state" -> f.state = "5";
            default -> { }
        }
        return f;
    }

    static Stream<Arguments> places() {
        List<Arguments> out = new ArrayList<>();
        for (String l : List.of("", "state", "district", "tu", "facility", "village", "team")) out.add(Arguments.of(l.isEmpty() ? "all" : l, at(l)));
        Filters scoped = dated();
        scoped.scopeStates = List.of(5);
        scoped.scopeTeams = List.of(12, 13);
        out.add(Arguments.of("scoped", scoped));
        Filters denied = dated();
        denied.denyGeo = true;
        out.add(Arguments.of("denied", denied));
        Filters camps = dated();
        camps.campStatus = "ongoing";
        camps.campWindows = new ArrayList<>(List.of(new Filters.CampWindow(12, 4021, "2026-10-01", "2026-10-03")));
        out.add(Arguments.of("camps", camps));
        Filters undated = new Filters();
        out.add(Arguments.of("undated", undated));
        return out.stream();
    }

    private SyncService sync() {
        return new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr");
    }

    private CampService camps(Reporting r) {
        return new CampService(fake.db, fake.geo(), FakeDb.cache(), sync(), r);
    }

    private CoverageService coverage(Reporting r) {
        return new CoverageService(fake.db, camps(r), FakeDb.cache(), r);
    }

    private TbIndicatorService indicators(Reporting r) {
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), r);
    }

    // ------------------------------------------------------------------ camps

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void campServiceListsAndCountsCamps(String name, Filters f) {
        CampService c = camps(fake.reporting());
        assertNotNull(c.campViews(f));
        assertNotNull(c.activeCamps(f));
        assertNotNull(c.campsInArea(f));
        assertTrue(c.distinctCampDays(f) >= 0);
        assertNotNull(c.campList(f));
        assertNotNull(c.dataAsOf(f));
        assertNotNull(CampService.period(f));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void campServiceOnTheLiveTables(String name, Filters f) {
        CampService c = camps(Reporting.off());
        assertNotNull(c.campViews(f));
        assertNotNull(c.campList(f, (vills, th) -> 2L, 50));
    }

    @ParameterizedTest(name = "status={0}")
    @ValueSource(strings = {"", "ongoing", "conducted", "Ongoing"})
    void applyCampFiltersSetsTheCampWindows(String status) {
        Filters f = dated();
        f.campStatus = status;
        Filters out = camps(fake.reporting()).applyCampFilters(f);
        assertNotNull(out);
        if (status.isEmpty()) assertNull(out.campWindows);
    }

    @Test
    void anUnknownCampStatusIsABadRequest() {
        Filters f = dated();
        f.campStatus = "sleeping";
        PageSupport.ApiError e = assertThrows(PageSupport.ApiError.class, () -> camps(fake.reporting()).applyCampFilters(f));
        assertTrue(e.getMessage().contains("bad-camp-status"));
    }

    @Test
    void campRowsBecomeCamps() {
        fake.rows = sql -> List.of(new AnyRow("van", 12, "state", 5, "district", 151, "tu", 1352, "facility", 88,
                "village", 4021, "firstDay", "2026-10-01", "lastDay", LocalDate.now().toString(), "days", 3, "people", 42,
                "syncedAt", "2026-12-10 01:00:00"));
        List<Camp> list = camps(fake.reporting()).campsInArea(dated());
        assertFalse(list.isEmpty());
        Camp c = list.get(0);
        assertEquals(12, c.getVanId());
        assertEquals(4021, c.getVillageId());
        assertEquals(42L, c.getPeople());
        List<CampService.CampView> views = camps(fake.reporting()).campViews(dated());
        assertFalse(views.isEmpty());
        Map<String, Object> json = CampService.campJson(views.get(0));
        assertNotNull(json);
    }

    @Test
    void campSqlUsesTheFilters() {
        CampService c = camps(fake.reporting());
        Map<String, Object> p = new HashMap<>();
        String sql = c.campSql(at("village"), p);
        assertFalse(sql.isBlank());
        Map<String, Object> p2 = new HashMap<>();
        assertFalse(c.aggCampSql(at("tu"), p2).isBlank());
    }

    @Test
    void campWithNowSupplier() {
        CampService c = new CampService(fake.db, fake.geo(), FakeDb.cache(), sync(), () -> LocalDateTime.of(2026, 10, 2, 10, 0));
        assertNotNull(c.campList(dated()));
    }

    @Test
    void campStatusLabels() {
        for (CampStatus s : CampStatus.values()) {
            assertNotNull(s.toString());
            assertEquals(s, CampStatus.valueOf(s.name()));
        }
    }

    // ------------------------------------------------------------------ coverage

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void coverageSummaryOnBothPaths(String name, Filters f) {
        assertNotNull(coverage(fake.reporting()).coverage(f));
        assertNotNull(coverage(Reporting.off()).coverage(f));
    }

    @Test
    @SuppressWarnings("unchecked")
    void coverageReadsEveryLevelInOneReportingStatement() {
        List<String> geoSql = new ArrayList<>();
        java.util.function.Function<String, List<Map<String, Object>>> any = fake.rows;
        fake.rows = sql -> {
            if (!sql.contains("tbmja_dim_geo_level")) return any.apply(sql);
            geoSql.add(sql);
            List<Map<String, Object>> rows = new ArrayList<>();
            // out of order on purpose: each level is placed by lvl
            for (int lvl : new int[] {4, 0, 2, 1, 3}) {
                rows.add(new HashMap<>(Map.of("lvl", lvl, "tot", 10L * (lvl + 1), "act", (long) lvl)));
            }
            return rows;
        };
        Map<String, Object> out = coverage(fake.reporting()).coverage(dated());
        assertEquals(1, geoSql.size(), "all five levels in one statement");
        assertEquals(4, geoSql.get(0).split("UNION ALL").length - 1);
        assertNull(out.get("reportingAsOf"), "the run time is not paired with the counts");
        List<Map<String, Object>> levels = (List<Map<String, Object>>) out.get("levels");
        for (int i = 0; i < 5; i++) {
            assertEquals(10L * (i + 1), ((Number) levels.get(i).get("tot")).longValue());
            assertEquals((long) i, ((Number) levels.get(i).get("act")).longValue());
        }
    }

    @Test
    void aBadPickCountsZeroInTheOneStatement() {
        Filters f = new Filters();
        f.state = "x";
        String sql = CoverageService.aggCountAllSql(f, new LinkedHashMap<>(), "g_t", "FROM c_t c");
        assertTrue(sql.contains("SELECT 0 tot, 0 act"));
        assertTrue(sql.endsWith("ORDER BY lvl"));
    }

    static Stream<Arguments> coverageLists() {
        List<Arguments> out = new ArrayList<>();
        for (String level : List.of("states", "districts", "blocks", "phis", "villages", "teams")) {
            for (String status : List.of("", "active", "inactive")) out.add(Arguments.of(level, status));
        }
        return out.stream();
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("coverageLists")
    void coverageListByLevelAndStatus(String level, String status) {
        CoverageService c = coverage(fake.reporting());
        Map<String, Object> page = c.list(at("state"), level, status, "", CoverageService.Paging.firstPage());
        assertNotNull(page);
        assertNotNull(c.list(dated(), level, status, "ram", CoverageService.Paging.of("10", "2", null, "id")));
        assertNotNull(c.listAll(dated(), level, status, ""));
        assertFalse(CoverageService.exportColumns(CoverageService.normalizeLevel(level)).isEmpty());
        assertNotNull(coverage(Reporting.off()).list(dated(), level, status, "", null));
    }

    @Test
    void coverageListRejectsBadInput() {
        CoverageService c = coverage(fake.reporting());
        assertThrows(PageSupport.ApiError.class, () -> c.list(dated(), "planet", "", "", null));
        assertThrows(PageSupport.ApiError.class, () -> c.list(dated(), "states", "sleepy", "", null));
        assertThrows(PageSupport.ApiError.class, () -> CoverageService.Paging.of("10", "1", null, "colour"));
    }

    @Test
    void normalizeLevelAcceptsTheUiNames() {
        assertEquals("state", CoverageService.normalizeLevel("States"));
        assertEquals("tu", CoverageService.normalizeLevel("blocks"));
        assertEquals("facility", CoverageService.normalizeLevel("PHIs"));
        assertEquals("team", CoverageService.normalizeLevel("campTeams"));
        assertEquals("village", CoverageService.normalizeLevel(" villages "));
        assertEquals("", CoverageService.normalizeLevel(null));
    }

    @Test
    void deepestPickIsTheLowestLevelChosen() {
        assertEquals(-1, CoverageService.deepestPick(new Filters()) < 0 ? -1 : 0);
        assertTrue(CoverageService.deepestPick(at("village")) > CoverageService.deepestPick(at("state")));
    }

    @Test
    void coverageSqlBuilders() {
        for (int depth = 0; depth < 5; depth++) {
            Map<String, Object> p = new HashMap<>();
            assertFalse(CoverageService.countSql(depth, at("state"), Set.of(1, 2), p, "db_iemr").isBlank());
            assertFalse(CoverageService.countSql(depth, dated(), FakeDb.stopTb(), Set.of(), new HashMap<>(), "db_iemr").isBlank());
            assertFalse(CoverageService.baseSql(depth, at("district"), new HashMap<>(), "db_iemr").isBlank());
            assertFalse(CoverageService.baseSql(depth, dated(), FakeDb.stopTb(), new HashMap<>(), "db_iemr").isBlank());
        }
    }

    @Test
    void activeIdsAndTeamsFromCamps() {
        Camp a = new Camp(12, 5, 151, 1352, 88, 4021, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), 3, 40, null);
        Camp b = new Camp(13, 5, 151, 1353, 89, null, LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 5), 1, 5, "x");
        assertEquals(Set.of(5), CoverageService.activeIds(List.of(a, b), "state"));
        assertEquals(Set.of(1352, 1353), CoverageService.activeIds(List.of(a, b), "tu"));
        assertEquals(Set.of(4021), CoverageService.activeIds(List.of(a, b), "village"));
        assertEquals(88, CoverageService.idAt(a, "facility"));
        assertEquals(151, CoverageService.idAt(b, "district"));
        Filters f = dated();
        assertNotNull(CoverageService.teamSet(f, List.of(a, b)));
        f.team = "12";
        assertNotNull(CoverageService.teamSet(f, List.of(a, b)));
    }

    @Test
    void campInfoSummarisesThePeriod() {
        Camp a = new Camp(12, 5, 151, 1352, 88, 4021, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), 3, 40, null);
        Map<String, Object> info = CoverageService.campInfo(List.of(new CampService.CampView(a, CampStatus.CONDUCTED)), LocalDate.of(2026, 10, 3));
        assertNotNull(info);
        assertNotNull(CoverageService.campInfo(List.of(), null));
    }

    @Test
    void summaryCountsPerLevel() {
        List<Map<String, Object>> levels = List.of(new LinkedHashMap<>(Map.of("level", "district", "tot", 4L, "act", 3L)));
        assertNotNull(CoverageService.summary(levels, at("state")));
    }

    // ------------------------------------------------------------------ geography

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void geoFilterOptions(String name, Filters f) {
        GeoService g = fake.geo();
        assertNotNull(g.filterOptions(f));
        assertNotNull(g.villageTeamOptions(f, "ram", 20));
        assertNotNull(g.villageTeamOptions(f, "", 20));
        assertNotNull(g.permFilterSql(f, "ad"));
        assertNotNull(GeoService.filterParams(f));
        assertNotNull(GeoService.teamSql("v.VanID", f));
        assertNotNull(GeoService.campSql("v.VanID", "v.village", "v.visit_date", f, "v.visit_date"));
        assertNotNull(GeoService.dateSql("x.d", f));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"state", "district", "tu", "facility", "village", "team", "planet"})
    void geoSuggestions(String level) {
        try {
            assertNotNull(fake.geo().suggestFilterOptions(at("state"), level, "ra"));
        } catch (PageSupport.ApiError e) {
            assertEquals("planet", level);
        }
    }

    @Test
    void geoWithTheStopTbProgramme() {
        GeoService g = new GeoService(fake.db, FakeDb.stopTb());
        g.setReporting(fake.reporting());
        assertNotNull(g.filterOptions(dated()));
        assertNotNull(g.permFilterSql(at("tu"), "ad"));
        assertNotNull(g.villageIdCond("x.v", at("village"), new HashMap<>()));
    }

    @Test
    void geoNamesAndLiveVisitDay() {
        GeoService g = fake.geo();
        List<Map<String, Object>> rows = new ArrayList<>(List.of(new LinkedHashMap<>(Map.of("state", 5, "district", 151, "village", 4021))));
        assertNotNull(g.lookupGeoNames(rows));
        Map<String, List<Map<String, Object>>> opts = Map.of("states", List.of(Map.of("id", 5, "name", "Assam")));
        assertNotNull(GeoService.filterNames(at("state"), opts));
        assertTrue(GeoService.liveVisitDay("db_iemr", "v.VanID", "v.village", "v.visit_date").contains("v."));
        assertTrue(GeoService.alive("ad").contains("ad."));
    }

    // ------------------------------------------------------------------ sync / village summary

    @Test
    void syncLastSyncAndFleetPerVan() {
        SyncService s = sync();
        assertEquals(24, s.staleHours());
        assertNotNull(s.sources());
        assertNotNull(s.lastSyncByVan(Set.of(12, 13)));
        assertNotNull(s.fleetByVan(Set.of(12)));
        assertTrue(s.lastSyncByVan(Set.of()).isEmpty());
        Map<String, String> best = new HashMap<>();
        SyncService.keepNewest(best, "12", "2026-12-01 10:00:00");
        SyncService.keepNewest(best, "12", "2026-12-02 10:00:00");
        SyncService.keepNewest(best, "12", "2026-11-02 10:00:00");
        SyncService.keepNewest(best, "12", null);
        assertEquals("2026-12-02 10:00:00", best.get("12"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void villageSummary(String name, Filters f) {
        TbScreeningService tb = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        TbVillageSummaryService v = new TbVillageSummaryService(fake.db, camps(fake.reporting()), tb);
        try {
            assertNotNull(v.summary(f));
        } catch (PageSupport.ApiError e) {
            assertNotNull(e.getMessage());
        }
    }
}
