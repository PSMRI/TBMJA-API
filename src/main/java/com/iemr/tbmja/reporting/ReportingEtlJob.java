package com.iemr.tbmja.reporting;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.config.database.MysqlUpEvent;
import com.iemr.tbmja.support.Log;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.net.InetAddress;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Rebuilds db_reporting from db_iemr / db_identity: every night at 2 AM India time ({@link #CRON}, {@link #ZONE}),
 * retried hourly from 3 to 7 AM ({@link #RETRY_CRON}) while no run has succeeded since that 2 AM, and once at startup
 * when no run succeeded in the last {@link #CATCH_UP_HOURS} hours (a missed or failed night is caught up). Runs left RUNNING by a stopped app are
 * marked FAILED by the next run.
 * The nightly run first re-reads the programme geography file ({@link com.iemr.tbmja.service.ProgramGeography#reload()}),
 * so the build and the dashboard both use the current file.
 *
 * <p>All statements run on one connection that holds the MySQL lock {@value #LOCK}, so with several
 * app instances only one builds. The tables are filled as {@code _new} copies and swapped in with one
 * RENAME TABLE; on failure the copies are dropped and the dashboard keeps the previous night's data.
 * Each run is a row in tbmja_etl_run_log. The build runs on its own thread, not the shared scheduler thread.</p>
 */
@Component
public class ReportingEtlJob {

    static final String LOCK = "tbmja.db_reporting.etl";

    /** When the nightly run starts (Spring cron: second minute hour day month weekday): 2 AM every day. */
    static final String CRON = "0 0 2 * * *";
    /** The hour of {@link #CRON}: a retry goes ahead when no run succeeded since then. */
    static final int NIGHTLY_HOUR = 2;
    static final String ZONE = "Asia/Kolkata";
    /** Retries after the nightly run, every hour from 3 to 7 AM: each runs only when no run succeeded since 2 AM that day. */
    static final String RETRY_CRON = "0 0 3-7 * * *";
    /** A startup run goes ahead when the last successful run finished longer ago than this (a missed night). */
    static final int CATCH_UP_HOURS = 24;

    private final DataSource dataSource;
    private final AppProperties props;
    private final Reporting reporting;
    private final ObjectMapper json;
    private final com.iemr.tbmja.service.ProgramGeography program;
    private final com.iemr.tbmja.service.SyncService sync;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private com.iemr.tbmja.support.DashCache cache;

    /** MySQL's "Lock wait timeout exceeded", also raised when a metadata lock is not granted in time. */
    static final int ER_LOCK_WAIT_TIMEOUT = 1205;
    /** How long one RENAME attempt may wait for its locks (seconds): readers queue behind it at most this long. */
    static final int SWAP_LOCK_WAIT_S = 5;
    /** RENAME attempts before the run fails (about 20 minutes with the pause below). */
    static final int SWAP_ATTEMPTS = 40;
    /** Pause between RENAME attempts, so the queued API reads run meanwhile. Tests set 0. */
    long swapPauseMs = 30_000;

    /** The dashboard cache, emptied after each successful run (absent in tests). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCache(com.iemr.tbmja.support.DashCache cache) {
        this.cache = cache;
    }

    public ReportingEtlJob(DataSource dataSource, AppProperties props,
                           Reporting reporting, ObjectMapper json, com.iemr.tbmja.service.ProgramGeography program,
                           com.iemr.tbmja.service.SyncService sync) {
        this.sync = sync;
        this.dataSource = dataSource;
        this.props = props;
        this.reporting = reporting;
        this.json = json;
        this.program = program;
    }

    @Scheduled(cron = CRON, zone = ZONE)
    public void nightly() {
        // Every instance re-reads the file (its dropdowns and cards use it), not only the one that builds
        program.reload();
        start("nightly");
    }

    /** A nightly run that failed or did not start (app down at 2 AM) is tried again in the early morning. */
    @Scheduled(cron = RETRY_CRON, zone = ZONE)
    public void retry() {
        start("retry");
    }

    @EventListener(MysqlUpEvent.class)
    public void onMysqlUp() {
        start("startup");
    }

    /** Starts a run on its own thread unless one is already running here. */
    void start(String trigger) {
        if (!running.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                run(trigger);
            } catch (RuntimeException err) {
                Log.error("reporting.etl_crash", Log.err(err));
            } finally {
                running.set(false);
            }
        }, "reporting-etl");
        t.setDaemon(true);
        t.start();
    }

    void run(String trigger) {
        String R = props.getReporting().getSchema();
        String I = props.getMysql().getIemr();
        String D = props.getMysql().getIdentity();
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            // JDBC setter, so the pool restores the isolation level when the connection goes back
            int isolation = c.getTransactionIsolation();
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            String sqlMode = string(c, "SELECT @@SESSION.sql_mode");
            try {
                runLocked(c, I, D, R, trigger);
            } finally {
                try (PreparedStatement ps = c.prepareStatement("SET SESSION sql_mode = ?")) {
                    ps.setString(1, sqlMode == null ? "" : sqlMode);
                    ps.execute();
                }
                c.setTransactionIsolation(isolation);
            }
        } catch (SQLException err) {
            Log.error("reporting.etl_failed", Log.err(err, Map.of("trigger", trigger)));
        }
    }

    private void runLocked(Connection c, String I, String D, String R, String trigger) throws SQLException {
        if (!lock(c)) {
            Log.info("reporting.etl_skipped", Map.of("trigger", trigger, "reason", "another instance is building"));
            return;
        }
        try {
            abandonStale(c, R);
            String skip = skipReason(c, R, trigger);
            if (skip != null) {
                Log.info("reporting.etl_skipped", Map.of("trigger", trigger, "reason", skip));
                return;
            }
            build(c, I, D, R, trigger);
        } finally {
            unlock(c);
        }
    }

    /**
     * Marks the runs left RUNNING as FAILED ("abandoned"): this connection holds {@value #LOCK}, so no other run is alive
     * and a RUNNING row is one whose app stopped mid-run. Best effort: the run goes on when this fails.
     */
    private static void abandonStale(Connection c, String R) {
        try {
            int n = exec(c, "UPDATE " + R + ".tbmja_etl_run_log SET finished_at = NOW(3), status = 'FAILED',"
                    + " error = 'abandoned: the app stopped before the run finished' WHERE status = 'RUNNING'");
            if (n > 0) Log.warn("reporting.etl_abandoned", Map.of("runs", n));
        } catch (SQLException err) {
            Log.warn("reporting.etl_abandon_failed", Log.err(err));
        }
    }

    /** The clock the retry measures "since 2 AM" with; tests set a fixed one. */
    java.time.Clock clock = java.time.Clock.system(java.time.ZoneId.of(ZONE));

    /**
     * Milliseconds since the latest 2 AM ({@link #NIGHTLY_HOUR}, India time), exact: the retry counts a success
     * finished at 2 AM or later ({@code >=}), never one at 01:59:30. Measured back from NOW(3) in SQL, so the
     * database's own time zone does not matter.
     */
    long millisSinceNightly() {
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now(clock).withZoneSameInstant(java.time.ZoneId.of(ZONE));
        java.time.ZonedDateTime nightly = now.toLocalDate().atTime(NIGHTLY_HOUR, 0).atZone(now.getZone());
        if (now.isBefore(nightly)) nightly = nightly.minusDays(1);
        return java.time.Duration.between(nightly, now).toMillis();
    }

    /** Null to go ahead; else why this run is not needed. */
    private String skipReason(Connection c, String R, String trigger) throws SQLException {
        // retry: the 2 AM build has not succeeded yet (failed, cut off or never started), whatever ran the day before
        if ("retry".equals(trigger)) {
            Long n = scalar(c, "SELECT COUNT(*) FROM " + R + ".tbmja_etl_run_log WHERE status = 'SUCCESS'"
                    + " AND finished_at >= NOW(3) - INTERVAL " + millisSinceNightly() * 1000 + " MICROSECOND");
            return n != null && n > 0 ? "a run succeeded since the 2 AM run" : null;
        }
        // startup: catch up a missed night, not rebuild data that is fresh
        if ("startup".equals(trigger)) {
            Long n = scalar(c, "SELECT COUNT(*) FROM " + R + ".tbmja_etl_run_log WHERE status = 'SUCCESS'"
                    + " AND finished_at > NOW() - INTERVAL " + CATCH_UP_HOURS + " HOUR");
            return n != null && n > 0 ? "a run succeeded in the last " + CATCH_UP_HOURS + " hours" : null;
        }
        Long recent = scalar(c, "SELECT COUNT(*) FROM " + R + ".tbmja_etl_run_log WHERE status = 'SUCCESS'"
                + " AND finished_at > NOW() - INTERVAL " + Math.max(0, props.getReporting().getMinGapMinutes()) + " MINUTE");
        return recent != null && recent > 0 ? "another instance finished a run recently" : null;
    }

    private void build(Connection c, String I, String D, String R, String trigger) throws SQLException {
        long t0 = System.currentTimeMillis();
        // Lenient conversions (zero dates, text ids) as the live queries compare them; restored in run()
        exec(c, "SET SESSION sql_mode = ''");
        requireMigratedTables(c, R);
        String startedAt = string(c, "SELECT DATE_FORMAT(NOW(3), '%Y-%m-%d %H:%i:%s.%f')");
        long runId = insertRun(c, R, trigger, startedAt);
        Log.info("reporting.etl_start", Map.of("trigger", trigger, "run", runId));
        Map<String, Object> counts = new LinkedHashMap<>();
        String step = "prepare";
        Map<String, String> settled;
        java.util.Set<String> unchanged = new java.util.HashSet<>();
        try {
            for (String sql : ReportingEtlSql.prepare(R)) exec(c, sql);
            // copies of the source tables the APIs read (profile, names, masters): first, as they are plain copies
            List<ReportingEtlSql.Step> steps = new ArrayList<>();
            // a master whose source is unchanged since its last copy keeps its live copy: no _new copy, no swap
            Map<String, String> changed = new LinkedHashMap<>();
            Map<String, String> known = fingerprints(c, R);
            for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) {
                String schema = m.identity() ? D : I;
                String src = schema + "." + m.table();
                List<String> cols = columns(c, schema, m.table());
                if (cols.isEmpty()) throw new SQLException("source table missing: " + src);
                String fp = fingerprint(c, schema, m, cols);
                if (fp.equals(known.get(m.name())) && tableExists(c, R, m.name())) {
                    unchanged.add(m.name());
                    exec(c, "DROP TABLE IF EXISTS " + R + "." + m.name() + "_new");
                    continue;
                }
                changed.put(m.name(), fp);
                List<String> drop = m.drop().stream().filter(cols::contains).toList();
                for (String sql : ReportingEtlSql.mirrorPrepare(R, m, src, drop)) exec(c, sql);
                steps.addAll(ReportingEtlSql.mirrorSteps(R, m, src, cols.stream().filter(x -> !drop.contains(x)).toList()));
            }
            steps.addAll(ReportingEtlSql.build(I, D, R, program));
            // the profile's denormalised tables: after the build (members read tbmja_fact_ben_map_new)
            for (ReportingProfileSql.Derived d : ReportingProfileSql.tables(I, D, R)) {
                for (String sql : ReportingProfileSql.prepare(R, d)) exec(c, sql);
                // the profile's sections fill a row in turns: a section an id has no row for must stay NULL, not
                // the source column's default (CREATE ... AS SELECT copies defaults such as id 0)
                if (d.name().equals("tbmja_fact_ben_profile")) {
                    String alter = nullableNoDefaults(c, R, d.name() + "_new", "id_key");
                    if (alter != null) exec(c, alter);
                }
                steps.addAll(d.fill());
            }
            steps.addAll(ReportingEtlSql.vanSync(R, syncTables()));
            for (ReportingEtlSql.Step s : steps) {
                step = s.name();
                long st = System.currentTimeMillis();
                int rows = exec(c, s.sql());
                long ms = System.currentTimeMillis() - st;
                counts.put(s.name(), rows);
                Log.info("reporting.etl_step", Map.of("run", runId, "step", s.name(), "rows", rows, "ms", ms));
            }
            // fingerprints taken again now the copies are filled: a source that changed during its copy must not
            // be recorded as copied, or a later run could skip a copy that does not match the source
            settled = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : changed.entrySet()) {
                ReportingEtlSql.Mirror m = mirror(e.getKey());
                String schema = m.identity() ? D : I;
                String after = fingerprint(c, schema, m, columns(c, schema, m.table()));
                settled.put(e.getKey(), after.equals(e.getValue()) ? e.getValue() : null);
            }
            step = "swap";
            // the RENAME is the publication: from here on the new tables are live
            swap(c, R, unchanged, runId);
        } catch (SQLException | RuntimeException err) {
            long ms = System.currentTimeMillis() - t0;
            Log.error("reporting.etl_failed", Log.err(err, Map.of("run", runId, "step", step)));
            for (String sql : ReportingEtlSql.abandon(R)) {
                try {
                    exec(c, sql);
                } catch (SQLException ignored) {
                    // best effort; the next run drops the copies first anyway
                }
            }
            try {
                finishRun(c, R, runId, "FAILED", ms, counts, step + ": " + err.getMessage());
            } catch (SQLException logErr) {
                Log.error("reporting.etl_log_failed", Log.err(logErr));
            }
            reporting.invalidate();
            return;
        }
        publish(c, R, runId, startedAt, t0, counts, settled, unchanged.size());
    }

    /**
     * After the RENAME the new tables are live: the run is published whatever happens next. Records the master
     * fingerprints, marks the run SUCCESS, sets the data time and empties the cache; a failed fingerprint or cleanup
     * statement is logged and noted on the run, never turned into a FAILED run.
     */
    private void publish(Connection c, String R, long runId, String startedAt, long t0, Map<String, Object> counts,
                         Map<String, String> settled, int unchanged) {
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, String> e : settled.entrySet()) {
            try {
                if (e.getValue() != null) saveFingerprint(c, R, e.getKey(), e.getValue());
                else forgetFingerprint(c, R, e.getKey());
            } catch (SQLException err) {
                problems.add("fingerprint " + e.getKey() + ": " + err.getMessage());
            }
        }
        long moved = settled.values().stream().filter(java.util.Objects::isNull).count();
        Log.info("reporting.etl_masters", Map.of("run", runId, "copied", settled.size(), "unchanged", unchanged,
                "changedDuringCopy", moved));
        try {
            for (String sql : ReportingEtlSql.cleanup(R)) exec(c, sql);
            // source copies no longer read (replaced by denormalised tables): dropped
            for (String t : retiredCopies(c, R)) exec(c, "DROP TABLE IF EXISTS " + R + ".`" + t + "`");
        } catch (SQLException | RuntimeException err) {
            // the next run drops _old tables and empties the working tables first
            problems.add("cleanup: " + err.getMessage());
        }
        if (!problems.isEmpty()) {
            Log.warn("reporting.etl_cleanup_failed", Map.of("run", runId, "problems", problems));
        }
        long ms = System.currentTimeMillis() - t0;
        try {
            finishRun(c, R, runId, "SUCCESS", ms, counts, problems.isEmpty() ? null : "published; " + String.join("; ", problems));
        } catch (SQLException err) {
            Log.error("reporting.etl_log_failed", Log.err(err));
        }
        reporting.markSuccess(startedAt.substring(0, 19));
        // cached answers were computed from the old tables: drop them, the next request reads the new ones
        long evicted = cache == null ? 0 : cache.evictAll();
        Log.info("reporting.etl_done", Map.of("run", runId, "ms", ms, "cacheEvicted", evicted));
    }

    private static ReportingEtlSql.Mirror mirror(String name) {
        for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) if (m.name().equals(name)) return m;
        throw new IllegalStateException("unknown mirror " + name);
    }

    // ---------------------------------------------------------------- JDBC helpers (one connection, no timeout)

    private static boolean lock(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT GET_LOCK(?, 0)")) {
            ps.setString(1, LOCK);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        }
    }

    private static void unlock(Connection c) {
        try (PreparedStatement ps = c.prepareStatement("SELECT RELEASE_LOCK(?)")) {
            ps.setString(1, LOCK);
            ps.executeQuery().close();
        } catch (SQLException err) {
            Log.warn("reporting.etl_unlock_failed", Log.err(err));
        }
    }

    /**
     * The RENAME needs an exclusive metadata lock on every live table, and while it waits MySQL queues every new read
     * of those tables behind it: the APIs then time out on even the smallest query. A session that keeps a transaction
     * open on one of the tables (a SQL client left without COMMIT) would hold it off for hours. So each attempt waits at
     * most {@link #SWAP_LOCK_WAIT_S}, then lets the readers through, logs who holds the tables and tries again; after
     * {@link #SWAP_ATTEMPTS} the run fails and yesterday's tables stay live.
     */
    private void swap(Connection c, String R, java.util.Set<String> unchanged, long runId) throws SQLException {
        Long before = scalar(c, "SELECT @@SESSION.lock_wait_timeout");
        exec(c, "SET SESSION lock_wait_timeout = " + SWAP_LOCK_WAIT_S);
        try {
            for (int attempt = 1; ; attempt++) {
                try {
                    exec(c, ReportingEtlSql.swap(R, unchanged));
                    return;
                } catch (SQLException err) {
                    if (err.getErrorCode() != ER_LOCK_WAIT_TIMEOUT || attempt >= SWAP_ATTEMPTS) throw err;
                    Log.warn("reporting.etl_swap_waiting", Map.of("run", runId, "attempt", attempt,
                            "blockers", blockers(c, R)));
                    try {
                        Thread.sleep(swapPauseMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw err;
                    }
                }
            }
        } finally {
            try {
                exec(c, "SET SESSION lock_wait_timeout = " + (before == null || before <= 0 ? 31_536_000L : before));
            } catch (SQLException err) {
                Log.warn("reporting.etl_lock_wait_restore_failed", Log.err(err));
            }
        }
    }

    /**
     * Best effort, for the log: the other sessions holding a lock on a table of {@code R}, as
     * "id user@host command seconds trx-started" (the transaction start shows one left open). Needs the PROCESS
     * privilege; "unknown" without it.
     */
    private static List<String> blockers(Connection c, String R) {
        List<String> out = new ArrayList<>();
        String sql = "SELECT DISTINCT p.ID, p.USER, p.HOST, p.COMMAND, p.TIME, x.trx_started"
                + " FROM performance_schema.metadata_locks ml"
                + " JOIN performance_schema.threads t ON t.THREAD_ID = ml.OWNER_THREAD_ID"
                + " JOIN information_schema.PROCESSLIST p ON p.ID = t.PROCESSLIST_ID"
                + " LEFT JOIN information_schema.INNODB_TRX x ON x.trx_mysql_thread_id = p.ID"
                + " WHERE ml.OBJECT_SCHEMA = ? AND ml.LOCK_STATUS = 'GRANTED' AND p.ID <> CONNECTION_ID() LIMIT 5";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, R);
            try (ResultSet rs = ps.executeQuery()) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<String> cols = new ArrayList<>();
                    for (int i = 1; i <= n; i++) cols.add(String.valueOf(rs.getObject(i)));
                    out.add(String.join(" ", cols));
                }
            }
        } catch (SQLException | RuntimeException err) {
            out.add("unknown: " + err.getMessage());
        }
        return out;
    }

    private static int exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.setQueryTimeout(0);
            st.execute(sql);
            int n = st.getUpdateCount();
            return Math.max(n, 0);
        }
    }

    /** The uploaded tables SyncService reads (m_synctabledetail with van and sync-date columns). */
    private List<ReportingEtlSql.SyncTable> syncTables() {
        List<ReportingEtlSql.SyncTable> out = new ArrayList<>();
        if (sync == null) return out;
        for (com.iemr.tbmja.service.SyncService.Source t : sync.sources()) {
            out.add(new ReportingEtlSql.SyncTable(t.schema(), t.table(), t.van(), t.synced(), t.syncedSnake()));
        }
        return out;
    }

    /** A table's columns in their order, empty when it does not exist. */
    private static List<String> columns(Connection c, String schema, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT column_name FROM information_schema.columns"
                + " WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position")) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }

    /**
     * ALTER making every column of {@code table} but {@code keep} nullable with no default (same type and
     * collation); null when none needs it.
     */
    static String nullableNoDefaults(Connection c, String schema, String table, String keep) throws SQLException {
        List<String> parts = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT column_name, column_type, is_nullable, column_default,"
                + " character_set_name, collation_name, extra FROM information_schema.columns"
                + " WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position")) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String col = rs.getString(1);
                    if (col.equals(keep)) continue;
                    boolean extra = rs.getString(7) != null && !rs.getString(7).isBlank();
                    if ("YES".equals(rs.getString(3)) && rs.getString(4) == null && !extra) continue;
                    String cs = rs.getString(5) == null ? "" : " CHARACTER SET " + rs.getString(5) + " COLLATE " + rs.getString(6);
                    parts.add("MODIFY `" + col + "` " + rs.getString(2) + cs + " NULL DEFAULT NULL");
                }
            }
        }
        return parts.isEmpty() ? null : "ALTER TABLE " + schema + ".`" + table + "` " + String.join(", ", parts);
    }

    /** Fingerprints of the master copies at their last copy (tbmja_etl_table_state). */
    private static Map<String, String> fingerprints(Connection c, String R) throws SQLException {
        Map<String, String> out = new HashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT table_name, fingerprint FROM " + R + ".tbmja_etl_table_state");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) out.put(rs.getString(1), rs.getString(2));
        }
        return out;
    }

    /**
     * A source table's content and the copy's definition: CHECKSUM TABLE (every row and column) plus the
     * copied columns, dropped columns and keys, so a changed row or a changed copy rule copies it again.
     */
    static String fingerprint(Connection c, String schema, ReportingEtlSql.Mirror m, List<String> cols) throws SQLException {
        String sum = null;
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("CHECKSUM TABLE `" + schema + "`.`" + m.table() + "`")) {
            if (rs.next()) sum = rs.getString(2);
        }
        String def = String.join(",", cols) + "|" + String.join(",", m.drop()) + "|" + String.join(",", m.keys());
        return (sum == null ? "none" : sum) + ":" + Integer.toHexString(def.hashCode());
    }

    private static void saveFingerprint(Connection c, String R, String table, String fp) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + R + ".tbmja_etl_table_state (table_name, fingerprint, copied_at)"
                + " VALUES (?, ?, NOW()) ON DUPLICATE KEY UPDATE fingerprint = VALUES(fingerprint), copied_at = NOW()")) {
            ps.setString(1, table);
            ps.setString(2, fp);
            ps.executeUpdate();
        }
    }

    /** The copy may not match any one state of its source: no fingerprint, so the next run copies it again. */
    private static void forgetFingerprint(Connection c, String R, String table) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + R + ".tbmja_etl_table_state WHERE table_name = ?")) {
            ps.setString(1, table);
            ps.executeUpdate();
        }
    }

    private static boolean tableExists(Connection c, String schema, String table) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM information_schema.tables"
                + " WHERE table_schema = ? AND table_name = ?")) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getLong(1) > 0;
            }
        }
    }

    /** tbmja_src_ tables in db_reporting that are no longer copied (not in ReportingEtlSql.MIRRORS). */
    private static List<String> retiredCopies(Connection c, String R) throws SQLException {
        java.util.Set<String> live = new java.util.HashSet<>();
        for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) live.add(m.name());
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = ? AND table_name LIKE 'tbmja\\_src\\_%'")) {
            ps.setString(1, R);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String t = rs.getString(1);
                    String base = t.replaceAll("_(new|old)$", "");
                    if (!live.contains(base)) out.add(t);
                }
            }
        }
        return out;
    }

    /**
     * Fails the run, before it logs or changes anything, when db_reporting lacks a table the job needs: the
     * tables come from AMRIT-DB's dbreporting migrations, not from this application.
     */
    private static void requireMigratedTables(Connection c, String R) throws SQLException {
        java.util.Set<String> have = new java.util.HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT table_name FROM information_schema.tables WHERE table_schema = ?")) {
            ps.setString(1, R);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) have.add(rs.getString(1).toLowerCase(java.util.Locale.ROOT));
            }
        }
        List<String> missing = ReportingEtlSql.migrated().stream().filter(t -> !have.contains(t)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(R + " is missing " + missing + ": apply the AMRIT-DB dbreporting migrations"
                    + " (V5__TBMJA_Dashboard_Reporting_Tables.sql) first");
        }
    }

    private static Long scalar(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : null;
        }
    }

    private static String string(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static long insertRun(Connection c, String R, String trigger, String startedAt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO " + R + ".tbmja_etl_run_log (trigger_type, status, host, started_at) VALUES (?, 'RUNNING', ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, trigger);
            ps.setString(2, host());
            ps.setString(3, startedAt);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    private void finishRun(Connection c, String R, long runId, String status, long ms,
                           Map<String, Object> counts, String error) throws SQLException {
        String countsJson;
        try {
            countsJson = json.writeValueAsString(counts);
        } catch (Exception e) {
            countsJson = String.valueOf(counts);
        }
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE " + R + ".tbmja_etl_run_log SET status = ?, finished_at = NOW(3), duration_ms = ?, row_counts = ?, error = ?"
                        + " WHERE id = ?")) {
            ps.setString(1, status);
            ps.setLong(2, ms);
            ps.setString(3, countsJson);
            ps.setString(4, error == null ? null : Log.clip(error, 4000));
            ps.setLong(5, runId);
            ps.executeUpdate();
        }
    }

    private static String host() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown";
        }
    }

}
