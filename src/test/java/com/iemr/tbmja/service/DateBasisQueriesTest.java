package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.disease.tb.TbIndicatorService;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.DashboardFixtures;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.web.PageSupport;

/**
 * dateBasis on the dashboard queries: none keeps each query's own date, registration moves from / to onto the
 * mapping row's registration date (the screening-day tables are skipped), screening onto a screening row.
 */
class DateBasisQueriesTest {

    private static final String REG_DATE = "m.created_date >= :from";
    /** The same on the nightly registration table (tbmja_agg_area_reg). */
    private static final String REG_DAY = "a.reg_day >= :from";
    // no del0 check: the fact table holds only live rows, and deleted = NULL rows (del0 = 0) are live
    private static final String SCREEN_EXISTS = "ds.ben_reg_id = m.ben_reg_id AND ds.visit_date >= :from";

    private final FakeDb fake = new FakeDb();

    private static Filters by(String basis) {
        Filters f = DashboardFixtures.dated();
        f.dateBasis = basis;
        return f;
    }

    /** The nightly area tables are not built yet (the first run after this code is deployed has not finished). */
    private void areaTablesNotBuilt() {
        fake.areaTablesBuilt = false;
    }

    private TbIndicatorService indicators() {
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
    }

    private TbScreeningService screening() {
        return new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
    }

    private CoverageService coverage() {
        Reporting r = fake.reporting();
        CampService camps = new CampService(fake.db, fake.geo(), FakeDb.cache(),
                new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr"), r);
        return new CoverageService(fake.db, camps, FakeDb.cache(), r);
    }

    // ------------------------------------------------------------------ indicators / cascade / follow-up

    @Test
    void noDateBasisReadsTheScreeningDayTable() {
        indicators().counts(by(""));
        assertTrue(fake.ran("tbmja_agg_screen_day"), fake.allSql());
        assertFalse(fake.ran(REG_DATE), fake.allSql());
    }

    @Test
    void registrationCountsPeopleRegisteredInThePeriod() {
        assertNotNull(indicators().counts(by("registration")));
        assertFalse(fake.ran("tbmja_agg_screen_day"), fake.allSql());
        assertTrue(fake.ran("tbmja_agg_area_reg a"), fake.allSql());
        assertTrue(fake.ran(REG_DAY), fake.allSql());
    }

    @Test
    void registrationCountsPeopleRegisteredInThePeriodBeforeTheAreaTablesAreBuilt() {
        areaTablesNotBuilt();
        TbIndicatorService s = indicators();
        assertNotNull(s.counts(by("registration")));
        assertFalse(fake.ran("tbmja_agg_screen_day"), fake.allSql());
        assertTrue(fake.ran(REG_DATE), fake.allSql());
        // the person's screening rows are on any date: no visit-date condition on them
        assertFalse(fake.ran("sc.visit_date >= :from"), fake.allSql());
    }

    @Test
    void registrationMonthsAreRegistrationMonths() {
        assertNotNull(indicators().indicators(by("registration")));
        assertTrue(fake.ran("SELECT a.r_month month"), fake.allSql());
        assertTrue(fake.ran("SELECT a.r_month month, COALESCE(SUM(a.people), 0) n"), fake.allSql());
    }

    @Test
    void registrationMonthsAreRegistrationMonthsBeforeTheAreaTablesAreBuilt() {
        areaTablesNotBuilt();
        assertNotNull(indicators().indicators(by("registration")));
        assertTrue(fake.ran("MIN(m.created_date) visit"), fake.allSql());
        assertTrue(fake.ran("SELECT MIN(rm.created_date) FROM"), fake.allSql());
    }

    @Test
    void registrationBreakdownLimitsTheAreaPeople() {
        assertNotNull(indicators().breakdown(by("registration"), "district"));
        assertTrue(fake.ran(REG_DAY), fake.allSql());
        areaTablesNotBuilt();
        assertNotNull(indicators().breakdown(by("registration"), "tu"));
        assertTrue(fake.ran(REG_DATE), fake.allSql());
    }

    @Test
    @SuppressWarnings("unchecked")
    void registrationFollowUpSplitsComeFromTheRegistrationTable() {
        assertNotNull(indicators().gapCounts(by("")).get("byDistrict"));
        assertNotNull(indicators().gapCounts(by("registration")).get("byDistrict"));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_area_reg a\nWHERE 1 = 1 AND a.reg_day >= :from"), fake.allSql());
    }

    @Test
    @SuppressWarnings("unchecked")
    void registrationFollowUpHasNoSplitsBeforeTheAreaTablesAreBuilt() {
        areaTablesNotBuilt();
        Map<String, Object> out = indicators().gapCounts(by("registration"));
        assertNull(out.get("byDistrict"));
        assertNull(out.get("teamBacklog"));
        assertFalse(((java.util.List<Object>) out.get("lists")).isEmpty());
        assertTrue(fake.ran(REG_DATE), fake.allSql());
    }

    // ------------------------------------------------------------------ screening service

    /** The weekly agg table's rows of a basis were read (R registration, S screening, D none). */
    private boolean aggBasis(String basis) {
        return fake.calls.stream().anyMatch(c -> c.sql().contains("tbmja_agg_screen_week") && basis.equals(c.params().get("wbasis")));
    }

    /** The nightly weekly agg table not built yet: the per-person query runs. */
    private void noWeeklyAgg() {
        fake.rows = sql -> {
            if (sql.contains("tbmja_agg_screen_week")) throw new IllegalStateException("Table doesn't exist");
            return List.of(com.iemr.tbmja.testsupport.FakeDb.AnyRow.forSql(sql));
        };
    }

    @Test
    void weeklyFollowsTheChosenDate() {
        screening().weeklyScreened(by("registration"));
        assertTrue(aggBasis("R"), fake.allSql());
        fake.calls.clear();
        screening().weeklyScreened(by("screening"));
        assertTrue(aggBasis("S"), fake.allSql());
        assertTrue(fake.ran("a.day >= :from"), fake.allSql());
        // the per-person query, until the agg table is built
        noWeeklyAgg();
        fake.calls.clear();
        screening().weeklyScreened(by("registration"));
        assertTrue(fake.ran("YEARWEEK(m.created_date, 1)"), fake.allSql());
        fake.calls.clear();
        screening().weeklyScreened(by("screening"));
        assertTrue(fake.ran("YEARWEEK(s.visit_date, 1)"), fake.allSql());
        assertTrue(fake.ran("s.visit_date >= :from"), fake.allSql());
    }

    @Test
    void weeklyWithoutDateBasisIsUnchanged() {
        screening().weeklyScreened(by(""));
        assertTrue(aggBasis("D"), fake.allSql());
        assertTrue(fake.ran("a.reg_day >= :from"), fake.allSql());
        noWeeklyAgg();
        fake.calls.clear();
        screening().weeklyScreened(by(""));
        assertTrue(fake.ran("YEARWEEK(COALESCE(s.visit_date, m.created_date), 1)"), fake.allSql());
    }

    @Test
    void matrixAndUnscreenedByRegistration() {
        // control: without dateBasis both read their pre-computed tables
        screening().matrixCounts(by(""));
        screening().unscreenedPopulation(by(""));
        assertTrue(fake.ran("tbmja_agg_matrix_day") && fake.ran("tbmja_agg_unscreened"), fake.allSql());
        fake.calls.clear();
        TbScreeningService s = screening();
        assertNotNull(s.matrixCounts(by("registration")));
        assertNotNull(s.unscreenedPopulation(by("registration")));
        assertFalse(fake.ran("tbmja_agg_matrix_day"), fake.allSql());
        assertFalse(fake.ran("tbmja_agg_unscreened a"), fake.allSql());
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_person_day a\nWHERE a.first = 1 AND a.reg_day >= :from"), fake.allSql());
        // the unscreened people: registered in the period, on the nightly registration rows
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_unscreened_area a\nWHERE 1 = 1 AND a.reg = 1 AND a.reg_day >= :from"),
                fake.allSql());
    }

    @Test
    void unscreenedByRegistrationBeforeTheAreaTablesAreBuilt() {
        areaTablesNotBuilt();
        assertNotNull(screening().unscreenedPopulation(by("registration")));
        assertNotNull(screening().matrixCounts(by("registration")));
        assertFalse(fake.ran("tbmja_agg_person_day"), fake.allSql());
        assertFalse(fake.ran("tbmja_agg_unscreened"), fake.allSql());
        assertTrue(fake.ran(REG_DATE), fake.allSql());
    }

    @Test
    void analysisByScreeningReadsScreeningRows() {
        screening().dashboardAnalysis(by(""));
        assertTrue(fake.ran("tbmja_agg_analysis"), fake.allSql());
        fake.calls.clear();
        // by screening date: each person on their first screening day in the period, on the nightly day table
        assertNotNull(screening().dashboardAnalysis(by("screening")));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_analysis_day a"), fake.allSql());
        assertTrue(fake.ran("a.day >= :from"), fake.allSql());
        // before the area tables are built: the live screening rows of the period
        areaTablesNotBuilt();
        fake.calls.clear();
        assertNotNull(screening().dashboardAnalysis(by("screening")));
        assertFalse(fake.ran("tbmja_agg_analysis"), fake.allSql());
        assertTrue(fake.ran("s.visit_date >= :from"), fake.allSql());
    }

    @Test
    void beneficiaryListByScreening() {
        try {
            assertNotNull(screening().beneficiaryList("", 1, 20, by("screening")));
        } catch (PageSupport.ApiError e) {
            assertNotNull(e.getMessage());
        }
        assertTrue(fake.ran(SCREEN_EXISTS), fake.allSql());
        // live screenings with deleted = NULL have del0 = 0: the screening-date check must not drop them
        assertFalse(fake.allSql().contains("ds.del0"), fake.allSql());
    }

    @Test
    void beneficiaryOutcomeListByRegistrationKeepsTheDates() {
        Filters f = by("registration");
        f.outcome = "noTx";
        try {
            assertNotNull(screening().beneficiaryList("", 1, 20, f));
        } catch (PageSupport.ApiError e) {
            assertNotNull(e.getMessage());
        }
        assertTrue(fake.ran(REG_DATE), fake.allSql());
        assertFalse(fake.ran("sr.visit_date >= :from"), fake.allSql());
    }

    // ------------------------------------------------------------------ coverage list (village screened column)

    @Test
    void coverageScreenedByRegistrationReadsThePersonFacts() {
        // control: without dateBasis the village list reads the pre-computed screened table
        assertNotNull(coverage().list(by(""), "villages", "", "", null));
        assertTrue(fake.ran("tbmja_agg_screened_village"), fake.allSql());
        fake.calls.clear();
        // by registration date: the people registered in the period with a symptom answer, on the area table
        assertNotNull(coverage().list(by("registration"), "villages", "", "", null));
        assertFalse(fake.ran("tbmja_agg_screened_village"), fake.allSql());
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_area_reg a\nWHERE 1 = 1 AND " + REG_DAY), fake.allSql());
        assertTrue(fake.ran("HAVING screened > 0"), fake.allSql());
        // a camp-status limit: each person on their first symptom-answer day in the period
        Filters camp = by("");
        camp.campWindows = List.of(new Filters.CampWindow(12, 4021, "2026-10-01", "2026-10-09"));
        fake.rows = sql -> List.of(sql.contains("multi_van") ? new AnyRow("multi_van", 0L) : AnyRow.forSql(sql));
        fake.calls.clear();
        assertNotNull(coverage().list(camp, "villages", "", "", null));
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_area_screen a\nWHERE a.kind = 4 AND"), fake.allSql());
        // before the area tables are built: the person facts
        areaTablesNotBuilt();
        fake.calls.clear();
        assertNotNull(coverage().list(by("registration"), "villages", "", "", null));
        assertTrue(fake.ran(REG_DATE), fake.allSql());
        assertFalse(fake.ran("tbmja_agg_area_reg"), fake.allSql());
    }

    // ------------------------------------------------------------------ helpers

    @Test
    void regOrScreenDateByBasis() {
        Reporting r = fake.reporting();
        assertEquals("AND m.created_date >= :from AND m.created_date < DATE_ADD(:to, INTERVAL 1 DAY)",
                r.regOrScreenDate("m", by("")));
        assertTrue(r.regOrScreenDate("m", by("screening")).contains("ds.ben_reg_id = m.ben_reg_id"));
        assertTrue(Reporting.byScreening(by("screening")));
        assertFalse(Reporting.byScreening(by("registration")));
    }

    @Test
    void drillLinksKeepTheDateBasis() {
        Filters f = by("registration");
        assertEquals("registration", PageSupport.carry(f).get("dateBasis"));
        assertNull(PageSupport.carry(by("")).get("dateBasis"));
    }
}
