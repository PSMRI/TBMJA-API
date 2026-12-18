package com.iemr.tbmja.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.Test;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.testsupport.FakeDb.Call;

/** Reporting.areaWhere: the area tables' state is read once per run; the nightly run builds them. */
class ReportingAreaTablesTest {

    private final FakeDb fake = new FakeDb();

    private long checks() {
        return fake.calls.stream().filter(c -> c.sql().contains("tables_published")).count();
    }

    @Test
    void theirStateIsReadOncePerRun() {
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertTrue(r.areaTables().built());
        assertTrue(r.areaTables().built());
        assertEquals(1, checks());
        // a new run: read again
        fake.reportingAsOf = "2026-12-11 02:00:00";
        r.invalidate();
        r.areaTables();
        assertEquals(2, checks());
    }

    @Test
    void theRunAndItsTablesAreKeptTogether() {
        Reporting r = new Reporting(fake.db, new AppProperties());
        Reporting.AreaTables first = r.areaTables();
        // a new run with someone's camp days on two vans: read again, never the old run's answer under the new run
        fake.reportingAsOf = "2026-12-11 02:00:00";
        fake.rows = sql -> List.of(sql.contains("multi_van") ? new AnyRow("multi_van", 1L) : AnyRow.forSql(sql));
        r.invalidate();
        Reporting.AreaTables second = r.areaTables();
        assertFalse(first.multiVan() && !second.multiVan());
        assertTrue(second.multiVan());
        assertTrue(r.areaTables().multiVan());
        assertEquals(2, checks());
    }

    @Test
    void withoutARunOrWhenTheyCannotBeReadTheyAreNotUsed() {
        fake.reportingAsOf = null;
        assertFalse(new Reporting(fake.db, new AppProperties()).areaTables().built());

        fake.reportingAsOf = "2026-12-10 02:00:00";
        fake.areaTablesBuilt = null;
        fake.rows = sql -> {
            if (sql.contains("tables_published")) throw new IllegalStateException("no access");
            return List.of(AnyRow.forSql(sql));
        };
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertNull(r.areaWhere(new Filters(), "a", new HashMap<>()));
        // not remembered: asked again next time
        r.areaTables();
        assertEquals(2, checks());
    }

    @Test
    void theAggregatesAreUsedOnlyOnceASuccessfulRunPublishedThem() {
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertNotNull(r.aggWhere(new Filters(), "a", new HashMap<>()));
        Call check = fake.calls.stream().filter(c -> c.sql().contains("tables_published")).findFirst().orElseThrow();
        assertTrue(check.sql().contains("JSON_CONTAINS_PATH(row_counts, 'all', :t0, :t1"), check.sql());
        assertTrue(check.sql().contains("WHERE status = 'SUCCESS'"), check.sql());
        assertEquals("$.\"tbmja_agg_screen_day\"", check.params().get("t0"));
        // read once per run
        r.aggWhere(new Filters(), "a", new HashMap<>());
        assertEquals(1, fake.calls.stream().filter(c -> c.sql().contains("tables_published")).count());

        // the live run did not publish them (an upgrade, before its first run succeeds): the per-person queries
        FakeDb before = new FakeDb();
        before.tablesPublished = false;
        assertNull(new Reporting(before.db, new AppProperties()).aggWhere(new Filters(), "a", new HashMap<>()));
        assertFalse(new Reporting(before.db, new AppProperties()).published(List.of("tbmja_fact_household_first")));

        // no run yet, or the log cannot be read (not remembered)
        FakeDb none = new FakeDb();
        none.reportingAsOf = null;
        assertFalse(new Reporting(none.db, new AppProperties()).published(List.of("x")));
        FakeDb broken = new FakeDb();
        broken.tablesPublished = null;
        broken.rows = sql -> {
            if (sql.contains("tables_published")) throw new IllegalStateException("no access");
            return List.of(AnyRow.forSql(sql));
        };
        Reporting b = new Reporting(broken.db, new AppProperties());
        assertFalse(b.published(List.of("x")));
        assertFalse(b.published(List.of("x")));
        assertEquals(2, broken.calls.stream().filter(c -> c.sql().contains("tables_published")).count());
    }

    @Test
    void noPlaceOrTeamLimitIsJustTheFirstCampDay() {
        fake.rows = sql -> List.of(new AnyRow("multi_van", 0L));
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertEquals(" AND a.camp_first = 1", r.areaWhere(new Filters(), "a", new HashMap<>()));
        Filters denied = new Filters();
        denied.denyGeo = true;
        assertTrue(r.areaWhere(denied, "a", new HashMap<>()).startsWith("AND 1 = 0"));
    }

    @Test
    void theNightlyRunBuildsAndSwapsThem() {
        List<String> names = ReportingProfileSql.tables("db_iemr", "db_identity", "db_reporting").stream()
                .map(ReportingProfileSql.Derived::name).toList();
        assertTrue(names.containsAll(ReportingProfileSql.AREA_TABLES));
        assertTrue(ReportingProfileSql.NAMES.containsAll(ReportingProfileSql.AREA_TABLES));
        // camp days before the tables that read them
        assertTrue(names.indexOf("tbmja_fact_camp_event") < names.indexOf("tbmja_agg_area_screen"));
        assertTrue(ReportingProfileSql.campEvents("R").contains("R.tbmja_agg_camp_day_new c"));
        assertTrue(ReportingProfileSql.areaScreen("R").contains("R.tbmja_fact_camp_event_new ce"));
        assertTrue(ReportingProfileSql.areaReg("R").contains("p.ben_reg_id IS NOT NULL any_scr"));
        assertTrue(ReportingProfileSql.gapAge("R").contains("R.tbmja_fact_tb_suspected_new sp"));
        assertTrue(ReportingProfileSql.unscreenedArea("R").contains("scr_ever"));
        assertTrue(ReportingProfileSql.personDay("R").contains("s.day <=> x.day"));
        assertTrue(ReportingProfileSql.personDay("R").contains("COALESCE(b.sputc, 0) sputc"));
        assertTrue(ReportingProfileSql.regArea("R").contains("r_age"));
        // no registration date: age on today, as the screened age groups, so both put the person in the same group
        assertTrue(ReportingProfileSql.regArea("R").contains("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15"));
        assertTrue(ReportingProfileSql.personDay("R").contains("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15"));
        assertTrue(ReportingProfileSql.householdDay("R", true).contains("ce.camp_first"));
        assertFalse(ReportingProfileSql.householdDay("R", false).contains("camp"));
        assertTrue(ReportingEtlSql.analysisSelect("R", true).endsWith("14, 15, 16, 17, 18"));
        assertTrue(ReportingEtlSql.analysisSelect("R", false).endsWith("13, 14"));
        assertTrue(ReportingProfileSql.screenWeek("R", true).contains("ce.camp_van, ce.camp_day, ce.camp_prev, camp_first"));
        assertEquals(ReportingProfileSql.screenWeek("R"), ReportingProfileSql.screenWeek("R", false));
        assertFalse(ReportingProfileSql.screenWeek("R").contains("camp"));
        assertTrue(ReportingProfileSql.analysisDay("R").contains("sc.del0 = 1 AND sc.visit_date IS NOT NULL"));
        assertTrue(names.indexOf("tbmja_fact_tb_suspected") < names.indexOf("tbmja_agg_gap_age"));
    }
}
