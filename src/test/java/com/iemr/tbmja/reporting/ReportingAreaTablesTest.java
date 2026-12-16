package com.iemr.tbmja.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/** Reporting.areaWhere: the area tables' state is read once per run; the nightly run builds them. */
class ReportingAreaTablesTest {

    private final FakeDb fake = new FakeDb();

    private long checks() {
        return fake.calls.stream().filter(c -> c.sql().contains("tables_found")).count();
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
    void withoutARunOrWhenTheyCannotBeReadTheyAreNotUsed() {
        fake.reportingAsOf = null;
        assertFalse(new Reporting(fake.db, new AppProperties()).areaTables().built());

        fake.reportingAsOf = "2026-12-10 02:00:00";
        fake.areaTablesBuilt = null;
        fake.rows = sql -> {
            if (sql.contains("tables_found")) throw new IllegalStateException("no access");
            return List.of(AnyRow.forSql(sql));
        };
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertNull(r.areaWhere(new Filters(), "a", new HashMap<>()));
        // not remembered: asked again next time
        r.areaTables();
        assertEquals(2, checks());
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
        assertTrue(ReportingProfileSql.householdDay("R", true).contains("ce.camp_first"));
        assertFalse(ReportingProfileSql.householdDay("R", false).contains("camp"));
        assertTrue(ReportingEtlSql.analysisSelect("R", true).endsWith("14, 15, 16, 17, 18"));
        assertTrue(ReportingEtlSql.analysisSelect("R", false).endsWith("13, 14"));
        assertTrue(names.indexOf("tbmja_fact_tb_suspected") < names.indexOf("tbmja_agg_gap_age"));
    }
}
