package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.testsupport.DashboardFixtures;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/**
 * The breakdown, the indicators and the follow-up counts by registration date or with a camp-status limit read the
 * nightly area tables (tbmja_agg_area_screen, tbmja_agg_area_reg) once they are built, and the per-person tables before.
 */
class AreaPrecomputeTest {

    private final FakeDb fake = new FakeDb();

    /** The area tables are built ({@code built}) and someone's camp days are on two vans ({@code multiVan}). */
    private TbIndicatorService service(boolean built, boolean multiVan) {
        fake.areaTablesBuilt = built;
        fake.rows = sql -> {
            if (sql.contains("multi_van")) return List.of(new AnyRow("multi_van", multiVan ? 1L : 0L));
            return List.of(AnyRow.forSql(sql));
        };
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
    }

    private static Filters byRegistration() {
        Filters f = DashboardFixtures.dated();
        f.dateBasis = Filters.REGISTRATION;
        return f;
    }

    private static Filters camp(String basis) {
        Filters f = DashboardFixtures.dated();
        f.dateBasis = basis;
        f.campWindows = List.of(new Filters.CampWindow(12, 4021, "2026-10-01", "2026-10-09"),
                new Filters.CampWindow(14, 4022, "2026-11-01", "2026-11-03"));
        return f;
    }

    private static TbIndicatorService.AreaLevel district() {
        return TbIndicatorService.areaLevel(DashboardFixtures.dated(), "district");
    }

    @Test
    void theBreakdownSumsTheAreaTables() {
        Map<String, Object> body = service(true, false).breakdown(DashboardFixtures.dated(), "district");
        assertNotNull(body.get("rows"));
        assertTrue(fake.ran("tbmja_agg_area_reg"));
        assertTrue(fake.ran("tbmja_agg_area_screen"));
        assertFalse(fake.ran("tbmja_fact_tb_screen"));
    }

    @Test
    void theBreakdownByScreeningDateCountsEveryoneEnumeratedAndThePeriodsScreening() {
        String sql = service(true, false).areaAggSql(DashboardFixtures.at("district"), district(), new HashMap<>());
        assertTrue(sql.contains("UNION ALL"));
        assertTrue(sql.contains("a.camp_first = 1"));
        assertTrue(sql.contains("a.prev_day IS NULL OR a.prev_day < :from"));
        assertTrue(sql.contains("CASE WHEN a.kind = 0 AND a.xabn = 1 THEN a.people END"));
        // enumerated: every registered person of the area, whatever the dates
        String enumerated = sql.substring(sql.indexOf("FROM db_reporting.tbmja_agg_area_reg"), sql.indexOf("UNION ALL"));
        assertFalse(enumerated.contains(":from"));
    }

    @Test
    void theBreakdownByRegistrationDateReadsOnlyTheRegistrationTable() {
        String sql = service(true, false).areaAggSql(byRegistration(), district(), new HashMap<>());
        assertTrue(sql.contains("tbmja_agg_area_reg"));
        assertFalse(sql.contains("tbmja_agg_area_screen"));
        assertTrue(sql.contains("a.reg_day >= :from"));
        assertTrue(sql.contains("CASE WHEN a.any_scr = 1 AND (a.sym = 1 OR a.xpres = 1) THEN a.people END"));
    }

    @Test
    void beforeTheFirstRunThatBuildsThemTheBreakdownReadsThePeople() {
        TbIndicatorService t = service(false, false);
        assertNull(t.areaAggSql(DashboardFixtures.dated(), district(), new HashMap<>()));
        assertNull(t.aggSql(byRegistration(), new HashMap<>()));
        assertNotNull(t.breakdown(DashboardFixtures.dated(), "district"));
        assertTrue(fake.ran("tbmja_fact_ben_map"));
        assertFalse(fake.ran("tbmja_agg_area_reg a"));
    }

    @Test
    void theIndicatorsAndFollowUpByRegistrationDateAreTheRegisteredPeoplesFlags() {
        TbIndicatorService t = service(true, false);
        String ind = t.aggSql(byRegistration(), new HashMap<>());
        assertTrue(ind.contains("FROM db_reporting.tbmja_agg_area_reg a"));
        assertTrue(ind.contains("CASE WHEN a.any_scr = 1 AND (1) THEN a.people END), 0) people"));
        assertTrue(ind.contains("a.any_scr = 1 AND (a.sym OR a.asym)"));
        assertTrue(ind.contains("a.any_scr = 1 AND (a.hist AND a.pos AND a.tx)"));
        String gaps = t.gapAggSql(byRegistration(), new HashMap<>());
        assertTrue(gaps.contains("a.any_scr = 1 AND ((a.sym OR a.xpres) AND a.sput = 0)"));
        assertNotNull(t.gapCounts(byRegistration()));
        // the per district and per team lists too
        assertTrue(fake.calls.stream().anyMatch(c -> c.sql().contains("tbmja_agg_area_reg a\nJOIN db_reporting.tbmja_dim_vanset")));
    }

    @Test
    void aCampStatusLimitIsSummedWhenEachPersonsCampDaysAreOnOneVan() {
        TbIndicatorService t = service(true, false);
        Map<String, Object> params = new HashMap<>();
        String ind = t.aggSql(camp(""), params);
        assertTrue(ind.contains("FROM db_reporting.tbmja_agg_area_screen a"));
        assertTrue(ind.contains("a.camp_van = :cv1 AND a.village_id = :cvl1"));
        assertTrue(ind.contains("(a.camp_prev IS NULL OR a.camp_prev < :cs0)"));
        assertFalse(ind.contains("camp_first"));
        assertEquals(14, params.get("cv1"));
        assertTrue(t.gapAggSql(camp(""), new HashMap<>()).contains("tbmja_agg_area_screen"));
        assertTrue(t.aggSql(camp(Filters.REGISTRATION), new HashMap<>()).contains("tbmja_agg_area_reg"));
        assertTrue(t.areaAggSql(camp(""), district(), new HashMap<>()).contains("a.camp_day >= :cs0"));
    }

    @Test
    void aCampStatusLimitReadsThePeopleWhenSomeonesCampDaysAreOnTwoVans() {
        TbIndicatorService t = service(true, true);
        assertNull(t.aggSql(camp(""), new HashMap<>()));
        assertNull(t.areaAggSql(camp(""), district(), new HashMap<>()));
        // without a camp limit the area tables still answer
        assertNotNull(t.areaAggSql(DashboardFixtures.dated(), district(), new HashMap<>()));
    }

    @Test
    void noMatchingCampMatchesNoOne() {
        Filters f = DashboardFixtures.dated();
        f.campWindows = List.of();
        String sql = service(true, false).aggSql(f, new HashMap<>());
        assertTrue(sql.contains("AND 1 = 0"));
    }

    @Test
    void theFollowUpAgeingCountsEachPersonOnTheirLastScreeningDayInThePeriod() {
        TbIndicatorService t = service(true, false);
        String dated = t.gapAgeingAggSql(DashboardFixtures.dated(), new HashMap<>());
        assertTrue(dated.contains("FROM db_reporting.tbmja_agg_gap_age a"));
        assertTrue(dated.contains("WHERE (a.next_day IS NULL OR a.next_day >= DATE_ADD(:to, INTERVAL 1 DAY)) AND a.day >= :from"));
        assertTrue(dated.contains("(((a.sym_upto >= :from) OR a.xpres) AND a.sput = 0) AND DATEDIFF(CURDATE(), a.day) <= 7"));
        assertTrue(dated.contains("DATEDIFF(CURDATE(), COALESCE(a.pos_day, a.day)) > 30"));
        assertTrue(dated.contains("a.camp_first = 1"));

        Filters onlyFrom = DashboardFixtures.dated();
        onlyFrom.to = "";
        assertTrue(t.gapAggSql(onlyFrom, new HashMap<>()).contains("a.day >= :from"));
        assertTrue(t.gapAgeingAggSql(onlyFrom, new HashMap<>()).contains("WHERE a.next_day IS NULL AND a.day >= :from"));
        Filters onlyTo = DashboardFixtures.dated();
        onlyTo.from = "";
        assertTrue(t.gapAgeingAggSql(onlyTo, new HashMap<>()).contains("a.sym_upto IS NOT NULL"));

        String all = t.gapAgeingAggSql(new Filters(), new HashMap<>());
        assertTrue(all.contains("WHERE a.next_day IS NULL  AND a.camp_first = 1") || all.contains("WHERE a.next_day IS NULL AND a.camp_first = 1"), all);
        assertTrue(all.contains("a.sym_seen = 1"));
        String reg = t.gapAgeingAggSql(byRegistration(), new HashMap<>());
        assertTrue(reg.contains("a.next_day IS NULL AND a.reg_day >= :from"), reg);

        assertNotNull(t.gapCounts(byRegistration()));
        assertTrue(fake.ran("tbmja_agg_gap_age a"));
    }

    @Test
    void theAgeingReadsThePeopleBeforeTheAreaTablesAreBuilt() {
        TbIndicatorService t = service(false, false);
        assertNull(t.gapAgeingAggSql(DashboardFixtures.dated(), new HashMap<>()));
        assertNotNull(t.gapCounts(DashboardFixtures.dated()));
        assertFalse(fake.ran("tbmja_agg_gap_age"));
        assertTrue(fake.ran("MAX(DATE(sc.visit_date)) last"));
    }

    @Test
    void theUnscreenedByRegistrationOrCampAreSummed() {
        service(true, false);
        com.iemr.tbmja.disease.tb.TbScreeningService s = new com.iemr.tbmja.disease.tb.TbScreeningService(
                fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        assertNotNull(s.unscreenedAgg(byRegistration()));
        assertTrue(fake.ran("CASE WHEN a.scr_ever = 0 THEN a.people ELSE 0 END"));
        assertNotNull(s.unscreenedAgg(camp("")));
        assertTrue(fake.ran("a.camp_van = :cv0"));
        assertTrue(fake.ran("WHEN (a.reg = 0 AND (a.prev_day IS NULL OR a.prev_day < :from)"));
        // two vans: the per-person query
        service(true, true);
        assertNull(new com.iemr.tbmja.disease.tb.TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting())
                .unscreenedAgg(camp("")));
    }

    @Test
    void theOutcomesPerMonthSexAndAgeAreSummed() {
        TbIndicatorService t = service(true, false);
        String dated = t.breakdownAggSql(DashboardFixtures.dated(), new HashMap<>());
        assertTrue(dated.startsWith("SELECT DATE_FORMAT(a.day, '%Y-%m') month, a.sex sex, CASE WHEN a.age_band = 9"));
        assertTrue(dated.contains("((a.sym_next IS NOT NULL AND a.sym_next < DATE_ADD(:to, INTERVAL 1 DAY))) OR ((a.asym_next"), dated);
        assertTrue(dated.contains("a.hist_next"));
        assertTrue(dated.contains("a.pos AND a.tx"));
        assertTrue(dated.endsWith("GROUP BY 1, 2, 3"));
        Filters onlyFrom = DashboardFixtures.dated();
        onlyFrom.to = "";
        assertTrue(t.breakdownAggSql(onlyFrom, new HashMap<>()).contains("((a.sym_next IS NOT NULL)) OR"));
        String all = t.breakdownAggSql(new Filters(), new HashMap<>());
        assertTrue(all.contains("a.f_month month") && all.contains("WHEN a.f_age_band <= 2 THEN 'Y'") && !all.contains("WHEN a.f_month IS NULL THEN 'O'") && all.contains("(a.f_sym = 1)"));
        String reg = t.breakdownAggSql(byRegistration(), new HashMap<>());
        assertTrue(reg.contains("a.r_month month, a.sex sex, a.r_age age"));
        assertTrue(reg.contains("WHERE a.first = 1 AND a.reg_day >= :from"));
        assertNotNull(t.countsAndBreakdown(DashboardFixtures.dated()));
        assertTrue(fake.ran("tbmja_agg_person_day a"));
        assertNull(service(false, false).breakdownAggSql(DashboardFixtures.dated(), new HashMap<>()));
    }

    @Test
    void theMatrixByRegistrationOrCampIsSummed() {
        service(true, false);
        TbScreeningService s = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        assertNotNull(s.matrixAgg(byRegistration()));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_person_day a\nWHERE a.first = 1 AND a.reg_day >= :from"));
        assertTrue(fake.ran("a.f_age_band = 0"));
        assertTrue(fake.ran("AND (a.f_sym = 1 OR a.f_asym = 1) THEN"), fake.allSql());
        fake.calls.clear();
        assertNotNull(s.matrixAgg(camp("")));
        assertTrue(fake.ran("a.age_band = 0"));
        assertTrue(fake.ran("(a.sym_next IS NOT NULL AND a.sym_next < DATE_ADD(:to, INTERVAL 1 DAY)) OR (a.asym_next"));
        assertTrue(fake.ran("a.camp_van = :cv0"));
        // not by registration, no camp: the screened matrix table
        fake.calls.clear();
        assertNotNull(s.matrixAgg(DashboardFixtures.dated()));
        assertTrue(fake.ran("tbmja_agg_matrix_day a"));
    }

    @Test
    void theSputumCountsAndTheEnumeratedPeopleAreSummed() {
        TbIndicatorService t = service(true, false);
        assertTrue(t.sputumCollected(DashboardFixtures.dated()) >= 0);
        assertTrue(fake.ran("SELECT COALESCE(SUM(a.people), 0) n\nFROM db_reporting.tbmja_agg_person_day a"));
        assertNotNull(t.indicators(byRegistration()));
        assertTrue(fake.ran("SELECT a.r_month month, COALESCE(SUM(a.people), 0) n"));
        assertTrue(fake.ran("AND a.sputc = 1\nGROUP BY 1"));
        assertTrue(fake.ran("SELECT a.sex sex, a.r_age age, DATE_FORMAT(a.day, '%Y-%m') month"));
        assertFalse(fake.ran("is_sputum_collected = 1"));
    }

    @Test
    void theSputumCountsAndTheEnumeratedPeopleReadThePeopleBeforeTheTablesAreBuilt() {
        TbIndicatorService t = service(false, false);
        assertTrue(t.sputumCollected(DashboardFixtures.dated()) >= 0);
        assertNotNull(t.indicators(DashboardFixtures.dated()));
        assertTrue(fake.ran("sp.is_sputum_collected = 1"));
        assertTrue(fake.ran("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15 THEN 'Y' ELSE 'O' END age"));
        assertFalse(fake.ran("tbmja_agg_reg_area"));
    }

    @Test
    void registrationsHouseholdsAndAnalysisWithACampLimitAreSummed() {
        service(true, false);
        TbScreeningService s = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        assertNotNull(s.registrationBreakdown(camp(""), false, 0));
        assertNotNull(s.householdBreakdown(camp(""), false, 0));
        assertNotNull(s.dashboardAnalysis(camp("")));
        assertNotNull(s.coverageCounts(camp("")));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_reg_area a"));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_household_camp a"));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_analysis_camp a"));
        assertTrue(fake.ran("a.camp_van = :cv0"));
        // without a camp limit: the tables as before
        fake.calls.clear();
        assertNotNull(new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting())
                .registrationBreakdown(DashboardFixtures.dated(), false, 0));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_reg_day a"));
    }

    @Test
    void breakdownRowsWithTheSameScreenedAreOrderedByAreaIdWhateverTheQueryOrder() {
        for (List<Long> order : List.of(List.of(30L, 7L, 12L), List.of(12L, 30L, 7L))) {
            FakeDb f = new FakeDb();
            f.rows = sql -> {
                if (sql.contains("SUM(x.enumerated) enumerated")) {
                    return order.stream().map(id -> (Map<String, Object>) new AnyRow("id", id, "enumerated", 10L,
                            "screened", id == 30L ? 9L : 5L)).toList();
                }
                return List.of(AnyRow.forSql(sql));
            };
            Map<String, Object> body = new TbIndicatorService(f.db, f.geo(), FakeDb.cache(), f.reporting())
                    .breakdown(DashboardFixtures.dated(), "village");
            List<?> rows = (List<?>) body.get("rows");
            assertEquals(List.of("30", "7", "12"), rows.stream().map(r -> ((Map<?, ?>) r).get("id")).toList());
        }
    }

    @Test
    void theWeeklyChartWithACampLimitAndTheAnalysisByScreeningDateAreSummed() {
        service(true, false);
        TbScreeningService s = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        assertNotNull(s.weeklyScreened(camp("")));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_screen_week_camp a"));
        assertNotNull(s.analysisSliceAgg(camp(Filters.SCREENING)));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_analysis_day a"));
        assertTrue(fake.ran("CASE WHEN a.sp_next IS NOT NULL AND a.sp_next < DATE_ADD(:to, INTERVAL 1 DAY) THEN 1 ELSE 0 END symP"));
        Filters fromOnly = DashboardFixtures.dated();
        fromOnly.dateBasis = Filters.SCREENING;
        fromOnly.to = "";
        assertNotNull(s.analysisSliceAgg(fromOnly));
        assertTrue(fake.ran("CASE WHEN a.sn_next IS NOT NULL THEN 1 ELSE 0 END symN"));
        assertTrue(fake.ran("a.camp_first = 1"));
    }

    @Test
    void theWeeklyChartAndTheAnalysisReadThePeopleBeforeTheTablesAreBuilt() {
        service(false, false);
        TbScreeningService s = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        assertNotNull(s.weeklyScreened(camp("")));
        assertNull(s.analysisSliceAgg(camp(Filters.SCREENING)));
        assertFalse(fake.ran("tbmja_agg_screen_week_camp"));
        assertFalse(fake.ran("tbmja_agg_analysis_day"));
    }

    @Test
    void withoutACampLimitOrRegistrationDateTheIndicatorsStayOnTheScreeningDayTable() {
        String sql = service(true, false).aggSql(DashboardFixtures.dated(), new HashMap<>());
        assertTrue(sql.contains("tbmja_agg_screen_day a"));
        assertFalse(sql.contains("camp_first"));
    }
}
