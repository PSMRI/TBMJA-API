package com.iemr.tbmja.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.service.ProgramGeography;
import com.iemr.tbmja.service.SyncService;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.JdbcFake;

/**
 * The nightly db_reporting build: the SQL it runs (ReportingEtlSql, ReportingProfileSql) and the job's flow on a
 * fake JDBC connection: lock, skip rules, missing migrations, run log RUNNING -> SUCCESS / FAILED, swap.
 */
class ReportingEtlTest {

    private static final String R = "db_reporting";
    private static final String I = "db_iemr";
    private static final String D = "db_identity";

    private final JdbcFake jdbc = new JdbcFake();
    private final FakeDb fake = new FakeDb();
    private final Reporting reporting = new Reporting(fake.db, new AppProperties());

    /** Answers the job's queries as a healthy db_reporting would: lock free, tables migrated, no recent run. */
    private List<Object[]> healthy(String sql) {
        if (sql.contains("GET_LOCK")) return rows(new Object[] {1});
        if (sql.contains("@@SESSION.sql_mode")) return rows(new Object[] {"STRICT_TRANS_TABLES"});
        if (sql.contains("tbmja_etl_run_log WHERE status")) return rows(new Object[] {0});
        if (sql.contains("DATE_FORMAT(NOW(3)")) return rows(new Object[] {"2026-12-11 02:00:00.123000"});
        if (sql.contains("COUNT(*) FROM information_schema.tables")) return rows(new Object[] {1});
        if (sql.contains("LIKE 'tbmja\\_src\\_%'")) return rows(new Object[] {"tbmja_src_retired"}, new Object[] {"tbmja_src_retired_old"});
        if (sql.contains("FROM information_schema.tables WHERE table_schema = ?")) {
            List<Object[]> out = new ArrayList<>();
            for (String t : ReportingEtlSql.migrated()) out.add(new Object[] {t});
            return out;
        }
        if (sql.contains("column_type")) {
            return rows(new Object[] {"id_key", "bigint", "NO", null, null, null, ""},
                    new Object[] {"name", "varchar(50)", "NO", "x", "utf8mb4", "utf8mb4_0900_ai_ci", ""},
                    new Object[] {"n", "int", "YES", null, null, null, ""},
                    new Object[] {"auto", "int", "YES", null, null, null, "auto_increment"});
        }
        if (sql.contains("information_schema.columns")) return rows(new Object[] {"BenRegID"}, new Object[] {"VanID"}, new Object[] {"Deleted"});
        if (sql.startsWith("CHECKSUM TABLE")) return rows(new Object[] {"t", "123456"});
        if (sql.contains("tbmja_etl_table_state")) return List.of();
        return rows(new Object[] {1});
    }

    private static List<Object[]> rows(Object[]... r) {
        return List.of(r);
    }

    private ReportingEtlJob job() {
        AppProperties props = new AppProperties();
        ReportingEtlJob j = new ReportingEtlJob(jdbc.dataSource(), props, reporting, new ObjectMapper(), ProgramGeography.all(),
                new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr"));
        j.setCache(FakeDb.cache());
        return j;
    }

    private String finalStatus() {
        List<JdbcFake.Ran> done = jdbc.matching("UPDATE " + R + ".tbmja_etl_run_log SET status");
        assertEquals(1, done.size(), "one finish per run");
        return String.valueOf(done.get(0).params().get(0));
    }

    // ------------------------------------------------------------------ the job

    @Test
    void aGoodRunBuildsSwapsAndRecordsSuccess() {
        jdbc.rows = this::healthy;
        job().run("manual");
        assertTrue(jdbc.ran("INSERT INTO " + R + ".tbmja_etl_run_log"), "run logged as RUNNING");
        assertTrue(jdbc.ran("RENAME TABLE"), "new tables swapped in");
        assertEquals("SUCCESS", finalStatus());
        assertTrue(jdbc.ran("INSERT INTO " + R + ".tbmja_etl_table_state"), "master fingerprints recorded");
        assertTrue(jdbc.ran("DROP TABLE IF EXISTS " + R + ".`tbmja_src_retired`"), "retired copies dropped");
        assertTrue(jdbc.ran("RELEASE_LOCK"), "lock released");
        assertTrue(jdbc.ran("SET SESSION sql_mode = ?"), "sql_mode restored");
        assertTrue(jdbc.ran("ALTER TABLE " + R + ".`tbmja_fact_ben_profile_new`"), "profile columns made nullable");
    }

    @Test
    void anUnchangedMasterIsNotCopiedAgain() {
        jdbc.rows = sql -> {
            if (sql.contains("SELECT table_name, fingerprint FROM")) {
                List<Object[]> out = new ArrayList<>();
                String fp = null;
                for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) {
                    String def = "BenRegID,VanID,Deleted|" + String.join(",", m.drop()) + "|" + String.join(",", m.keys());
                    fp = "123456:" + Integer.toHexString(def.hashCode());
                    out.add(new Object[] {m.name(), fp});
                }
                return out;
            }
            return healthy(sql);
        };
        job().run("manual");
        assertEquals("SUCCESS", finalStatus());
        assertFalse(jdbc.ran("INSERT INTO " + R + ".tbmja_etl_table_state"), "nothing copied, nothing re-recorded");
    }

    @Test
    void aFailingStepMarksTheRunFailedAndDropsTheCopies() {
        jdbc.rows = this::healthy;
        jdbc.failOn = sql -> sql.contains("INSERT INTO " + R + ".tbmja_fact_ben_new") || sql.contains("INSERT INTO " + R + ".tbmja_fact_ben_new ");
        job().run("manual");
        assertEquals("FAILED", finalStatus());
        assertFalse(jdbc.ran("RENAME TABLE"), "nothing published");
    }

    @Test
    void aFailingSwapIsAFailedRun() {
        jdbc.rows = this::healthy;
        jdbc.failOn = sql -> sql.startsWith("RENAME TABLE");
        job().run("manual");
        assertEquals("FAILED", finalStatus());
        JdbcFake.Ran fin = jdbc.matching("SET status").get(0);
        assertTrue(String.valueOf(fin.params().get(3)).startsWith("swap: "), String.valueOf(fin.params()));
    }

    @Test
    void aFailingCleanupStillPublishes() {
        jdbc.rows = this::healthy;
        // only after the swap: prepare() drops the same _old tables before the build
        jdbc.failOn = sql -> sql.contains("_old") && sql.startsWith("DROP") && jdbc.ran("RENAME TABLE");
        job().run("manual");
        assertEquals("SUCCESS", finalStatus());
        JdbcFake.Ran fin = jdbc.matching("SET status").get(0);
        assertTrue(String.valueOf(fin.params().get(3)).startsWith("published; "), String.valueOf(fin.params()));
    }

    @Test
    void anotherInstanceHoldingTheLockSkipsTheRun() {
        jdbc.rows = sql -> sql.contains("GET_LOCK") ? rows(new Object[] {0}) : healthy(sql);
        job().run("nightly");
        assertFalse(jdbc.ran("tbmja_etl_run_log (trigger_type"), "no run logged");
    }

    @Test
    void aRecentRunElsewhereSkipsTheNightlyRun() {
        jdbc.rows = sql -> sql.contains("tbmja_etl_run_log WHERE status") ? rows(new Object[] {1}) : healthy(sql);
        job().run("nightly");
        assertFalse(jdbc.ran("tbmja_etl_run_log (trigger_type"));
        assertTrue(jdbc.ran("RELEASE_LOCK"));
    }

    @Test
    void startupRunsOnlyWhenNoRunEverSucceeded() {
        jdbc.rows = sql -> sql.contains("tbmja_etl_run_log WHERE status") ? rows(new Object[] {2}) : healthy(sql);
        job().run("startup");
        assertFalse(jdbc.ran("tbmja_etl_run_log (trigger_type"));
    }

    @Test
    void missingMigrationsStopTheRunBeforeAnyChange() {
        jdbc.rows = sql -> sql.contains("FROM information_schema.tables WHERE table_schema = ?") && !sql.contains("LIKE")
                ? rows(new Object[] {"tbmja_fact_ben"}) : healthy(sql);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> job().run("manual"));
        assertTrue(e.getMessage().contains("V5__"), e.getMessage());
        assertFalse(jdbc.ran("tbmja_etl_run_log (trigger_type"));
    }

    @Test
    void noConnectionIsLoggedNotThrown() {
        jdbc.connectionFails = true;
        job().run("manual");
        assertTrue(jdbc.ran.isEmpty());
    }

    @Test
    void nullableNoDefaultsKeepsOnlyColumnsThatNeedIt() throws SQLException {
        jdbc.rows = this::healthy;
        String alter = ReportingEtlJob.nullableNoDefaults(jdbc.connection(), R, "t_new", "id_key");
        assertNotNull(alter);
        assertTrue(alter.contains("MODIFY `name` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci NULL DEFAULT NULL"), alter);
        assertTrue(alter.contains("MODIFY `auto`"), "a column with EXTRA is changed");
        assertFalse(alter.contains("`id_key`"), "the key is kept");
        assertFalse(alter.contains("MODIFY `n`"), "already nullable without a default");
        jdbc.rows = sql -> List.of();
        assertNull(ReportingEtlJob.nullableNoDefaults(jdbc.connection(), R, "t_new", "id_key"));
    }

    @Test
    void fingerprintCombinesTheChecksumAndTheCopyRule() throws SQLException {
        jdbc.rows = this::healthy;
        ReportingEtlSql.Mirror m = ReportingEtlSql.MIRRORS.get(0);
        String a = ReportingEtlJob.fingerprint(jdbc.connection(), I, m, List.of("a", "b"));
        String b = ReportingEtlJob.fingerprint(jdbc.connection(), I, m, List.of("a", "b", "c"));
        assertTrue(a.startsWith("123456:"), a);
        assertFalse(a.equals(b), "another column list is another copy");
        jdbc.rows = sql -> List.of();
        assertTrue(ReportingEtlJob.fingerprint(jdbc.connection(), I, m, List.of("a")).startsWith("none:"));
    }

    // ------------------------------------------------------------------ the SQL

    @Test
    void theBuildFillsNewTablesOnly() {
        List<ReportingEtlSql.Step> steps = ReportingEtlSql.build(I, D, R);
        assertTrue(steps.size() > 10);
        for (ReportingEtlSql.Step s : steps) {
            assertFalse(s.name().isBlank());
            assertFalse(s.sql().contains("CREATE TABLE IF NOT EXISTS"), s.name());
        }
        assertTrue(steps.stream().anyMatch(s -> s.name().startsWith("tbmja_stg_gap")), "follow-up flags are staged");
        List<ReportingEtlSql.Step> limited = ReportingEtlSql.build(I, D, R, FakeDb.stopTb());
        assertEquals(steps.size(), limited.size());
    }

    @Test
    void prepareSwapCleanupAndAbandon() {
        List<String> prep = ReportingEtlSql.prepare(R);
        assertFalse(prep.isEmpty());
        String swap = ReportingEtlSql.swap(R);
        assertTrue(swap.startsWith("RENAME TABLE"), swap);
        for (String t : ReportingEtlSql.swapped()) assertTrue(swap.contains(R + "." + t + "_new TO " + R + "." + t) || swap.contains(t), t);
        String one = ReportingEtlSql.MIRRORS.get(0).name();
        String partial = ReportingEtlSql.swap(R, Set.of(one));
        assertFalse(partial.contains(R + "." + one + "_new"), "an unchanged master keeps its live copy");
        assertFalse(ReportingEtlSql.cleanup(R).isEmpty());
        assertFalse(ReportingEtlSql.abandon(R).isEmpty());
        assertTrue(ReportingEtlSql.migrated().containsAll(List.of("tbmja_etl_run_log", "tbmja_etl_table_state", "tbmja_stg_gap")));
    }

    @Test
    void mirrorsCopyTheSourceTables() {
        for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) {
            String src = (m.identity() ? D : I) + "." + m.table();
            assertFalse(ReportingEtlSql.mirrorPrepare(R, m, src, m.drop()).isEmpty());
            List<ReportingEtlSql.Step> s = ReportingEtlSql.mirrorSteps(R, m, src, List.of("BenRegID", "VanID"));
            assertFalse(s.isEmpty());
            assertTrue(s.get(0).sql().contains(src), s.get(0).sql());
        }
        assertFalse(Reporting.mirrored(false).isEmpty());
        assertNotNull(Reporting.mirrored(true));
    }

    @Test
    void vanSyncAndHelpers() {
        List<ReportingEtlSql.Step> v = ReportingEtlSql.vanSync(R, List.of(
                new ReportingEtlSql.SyncTable(I, "t_benvisitdetail", "VanID", "SyncedDate", "synced_date")));
        assertFalse(v.isEmpty());
        assertTrue(ReportingEtlSql.vanSync(R, List.of()).size() >= 0);
        assertTrue(ReportingEtlSql.ageBand("p.dob", "p.visit").contains("p.dob"));
        assertTrue(ReportingEtlSql.filled("x.c").contains("x.c"));
        assertTrue(ReportingEtlSql.abnormalCxr("x.c").contains("abnormal"));
    }

    @Test
    void theProfileTables() {
        List<ReportingProfileSql.Section> sections = ReportingProfileSql.sections(I, D);
        assertFalse(sections.isEmpty());
        String shape = ReportingProfileSql.profileShape(sections);
        assertFalse(shape.isBlank());
        for (ReportingProfileSql.Section s : sections) {
            assertFalse(ReportingProfileSql.col(s, "p").isBlank());
            assertNotNull(ReportingProfileSql.sectionStep(R, s));
        }
        List<ReportingProfileSql.Derived> tables = ReportingProfileSql.tables(I, D, R);
        assertTrue(tables.stream().anyMatch(t -> t.name().equals("tbmja_fact_ben_profile")));
        // BenRegId -> AMRIT BeneficiaryID for withStopTbIds, kept to the ids documents, results and forms use
        ReportingProfileSql.Derived regid = tables.stream().filter(t -> t.name().equals("tbmja_fact_ben_regid")).findFirst().orElseThrow();
        assertTrue(regid.shape().contains(D + ".m_beneficiaryregidmapping"), regid.shape());
        assertTrue(regid.shape().contains(I + ".tb_diagnostic_document"), regid.shape());
        assertTrue(ReportingProfileSql.NAMES.contains("tbmja_fact_ben_regid"));
        // each household's first registered member, built from this run's people and households
        ReportingProfileSql.Derived first = tables.stream().filter(t -> t.name().equals("tbmja_fact_household_first")).findFirst().orElseThrow();
        assertTrue(first.shape().contains("ROW_NUMBER() OVER (PARTITION BY h.household_id"), first.shape());
        assertTrue(first.shape().contains("ORDER BY m.created_date IS NULL, m.created_date, m.ben_reg_id"), first.shape());
        assertTrue(first.shape().contains(R + ".tbmja_fact_ben_map_new") && first.shape().contains(R + ".tbmja_fact_ben_household_new"));
        assertTrue(first.keys().contains("ADD PRIMARY KEY (household_id)"));
        assertTrue(ReportingProfileSql.NAMES.contains("tbmja_fact_household_first"));
        for (ReportingProfileSql.Derived d : tables) {
            assertFalse(ReportingProfileSql.prepare(R, d).isEmpty());
            assertFalse(d.fill().isEmpty());
        }
    }

    @Test
    void reportingReadsTheRunLog() {
        assertTrue(reporting.ready());
        assertEquals("2026-12-10 02:00:00", reporting.asOf());
        reporting.markSuccess("2026-12-11 02:00:00");
        assertEquals("2026-12-11 02:00:00", reporting.asOf());
        reporting.invalidate();
        assertNotNull(reporting.snapshot());
        assertEquals("db_reporting.tbmja_fact_ben", reporting.table("tbmja_fact_ben"));
        assertEquals("db_reporting", reporting.schema());
        assertTrue(Reporting.abnormalCxr("c").contains("invalid"));
        assertFalse(Reporting.off().enabled());
        assertNull(Reporting.off().attempt("x", () -> "y"));
        assertEquals("y", reporting.attempt("x", () -> "y"));
        assertThrows(IllegalStateException.class, () -> reporting.attempt("x", () -> { throw new IllegalStateException("q"); }));
    }

    @Test
    void reportingWithoutARunIsNotReady() {
        fake.reportingAsOf = null;
        Reporting r = new Reporting(fake.db, new AppProperties());
        assertFalse(r.ready());
        assertNull(r.asOf());
        assertThrows(RuntimeException.class, () -> r.attempt("x", () -> "y"));
    }
}
