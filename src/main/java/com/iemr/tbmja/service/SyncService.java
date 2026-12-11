package com.iemr.tbmja.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Log;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * When each camp team (van) last synced to the central database, worked out the way AMRIT's own
 * sync and Fleet Management do it:
 * <ul>
 *   <li>The laptop uploads its rows; central saves each one with {@code Processed = 'P'},
 *       {@code SyncedDate = now()}, {@code SyncedBy} and the row's {@code VanID}
 *       (MMU-API GetDataFromVanAndSyncToDBImpl).</li>
 *   <li>The tables that are uploaded are listed in {@code db_iemr.m_synctabledetail} (the list
 *       Fleet's "Synced tables" query reads); master tables ({@code IsMaster = 1}) only flow
 *       central -> van and are skipped.</li>
 *   <li>Last successful sync of a van = newest sync date over those tables. Tables carry
 *       {@code SyncedDate} and/or {@code synced_date} (newer STOP-TB rows fill only the latter), so
 *       the newest of the two is used. {@code Processed} is not checked: on central it often stays
 *       'N' on rows that do have a sync date, and a sync date means the row reached central.</li>
 *   <li>Rows still waiting on the laptop (Processed N/U) or rejected (F) exist only on the
 *       laptop; Fleet receives them in the heartbeat ({@code db_fleet.device_sync}). They are added
 *       when db_fleet is on the same MySQL server, else left null.</li>
 * </ul>
 */
@Service
public class SyncService {

    /** An uploaded table, its van column and its sync-date columns (SyncedDate / synced_date; either may be null). */
    public record Source(String schema, String table, String van, String synced, String syncedSnake) {
        /** SQL for the row's sync time on alias {@code t}: the newer of the two columns when both exist. */
        String syncedExpr() {
            if (synced == null) return "t.`" + syncedSnake + "`";
            if (syncedSnake == null) return "t.`" + synced + "`";
            return "GREATEST(COALESCE(t.`" + synced + "`, t.`" + syncedSnake + "`), COALESCE(t.`" + syncedSnake + "`, t.`" + synced + "`))";
        }
    }

    private static final TypeReference<List<Map<String, String>>> SOURCES = new TypeReference<>() { };
    private static final TypeReference<Map<String, String>> TIMES = new TypeReference<>() { };
    private static final TypeReference<Map<String, Map<String, Object>>> FLEET = new TypeReference<>() { };
    private static final long SOURCES_TTL_MS = 6 * 60 * 60 * 1000L;
    /** Sync times change only when a laptop connects; a few minutes old is fine and saves many queries. */
    private static final long SYNC_TTL_MS = 5 * 60 * 1000L;

    private final NativeQueryRepository db;
    private final DashCache cache;
    private final int staleHours;
    private final String fleetDb;
    private final Reporting reporting;

    public SyncService(NativeQueryRepository db, DashCache cache, int staleHours, String fleetDb) {
        this(db, cache, staleHours, fleetDb, Reporting.off());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SyncService(NativeQueryRepository db, DashCache cache,
                       @Value("${app.sync.stale-hours:24}") int staleHours,
                       @Value("${app.sync.fleet-db:db_fleet}") String fleetDb, Reporting reporting) {
        this.reporting = reporting == null ? Reporting.off() : reporting;
        this.db = db;
        this.cache = cache;
        this.staleHours = staleHours;
        this.fleetDb = fleetDb;
    }

    public int staleHours() {
        return staleHours;
    }

    /** m_synctabledetail tables that have van + synced columns (read once, cached). */
    public List<Source> sources() {
        List<Map<String, String>> rows = cache.once("sync-sources", SOURCES_TTL_MS, SOURCES, () -> {
            List<Map<String, Object>> listed = NativeQueryRepository.checked("sync.tables", () -> db.sourceQuery(
                    "SELECT DISTINCT s.SchemaName sch, s.TableName tbl FROM " + db.iemrDb() + ".m_synctabledetail s\n"
                            + "WHERE (s.Deleted = 0 OR s.Deleted IS NULL) AND (s.IsMaster = 0 OR s.IsMaster IS NULL)\n"
                            + "  AND s.SchemaName IS NOT NULL AND s.TableName IS NOT NULL", Map.of()));
            Map<String, Object> params = new LinkedHashMap<>();
            List<String> pairs = new ArrayList<>();
            int i = 0;
            for (Map<String, Object> r : listed) {
                params.put("s" + i, String.valueOf(r.get("sch")).trim());
                params.put("t" + i, String.valueOf(r.get("tbl")).trim());
                pairs.add("(TABLE_SCHEMA = :s" + i + " AND TABLE_NAME = :t" + i + ")");
                i++;
            }
            List<Map<String, String>> found = new ArrayList<>();
            if (pairs.isEmpty()) {
                Log.warn("sync.no_tables", Map.of("why", "m_synctabledetail is empty"));
                return found;
            }
            Map<String, Map<String, String>> cols = new HashMap<>();
            for (Map<String, Object> c : NativeQueryRepository.checked("sync.columns", () -> db.sourceQuery(
                    "SELECT TABLE_SCHEMA s, TABLE_NAME t, COLUMN_NAME c FROM information_schema.COLUMNS WHERE "
                            + String.join(" OR ", pairs), params))) {
                String key = c.get("s") + "." + c.get("t");
                String col = String.valueOf(c.get("c"));
                cols.computeIfAbsent(key, k -> new HashMap<>()).put(col.toLowerCase(Locale.ROOT), col);
            }
            cols.forEach((key, have) -> {
                String van = have.get("vanid");
                String synced = have.get("synceddate");
                String syncedSnake = have.get("synced_date");
                if (van == null || (synced == null && syncedSnake == null)) return;
                int dot = key.indexOf('.');
                Map<String, String> m = new HashMap<>();
                m.put("schema", key.substring(0, dot));
                m.put("table", key.substring(dot + 1));
                m.put("van", van);
                if (synced != null) m.put("synced", synced);
                if (syncedSnake != null) m.put("syncedSnake", syncedSnake);
                found.add(m);
            });
            return found;
        });
        List<Source> out = new ArrayList<>();
        if (rows != null) {
            for (Map<String, String> r : rows) {
                if (r.get("synced") == null && r.get("syncedSnake") == null) continue;
                out.add(new Source(r.get("schema"), r.get("table"), r.get("van"), r.get("synced"), r.get("syncedSnake")));
            }
        }
        return out;
    }

    /**
     * Last successful sync per van: van id to "yyyy-MM-dd HH:mm:ss" (vans that never synced are absent). Read from
     * db_reporting.tbmja_fact_van_sync (built by the nightly job, so as of that run) when it is ready and filled;
     * else worked out live over every uploaded table.
     */
    @SuppressWarnings("unchecked")
    public Map<Integer, String> lastSyncByVan(Set<Integer> vans) {
        if (vans.isEmpty()) return Map.of();
        Map<Integer, String> nightly = reporting.attempt("sync.byVan.nightly", () -> {
            Map<String, Object> params = new LinkedHashMap<>();
            String t = reporting.table("tbmja_fact_van_sync");
            List<Map<String, Object>> rows = db.iemr("SELECT v.van_id van, DATE_FORMAT(v.last_sync, '%Y-%m-%d %H:%i:%s') at\n"
                    + "FROM " + t + " v WHERE v.van_id IN (" + vanList(vans, params) + ")", params);
            // an empty table (no run filled it yet) is not "no van ever synced": ask the live tables
            if (rows.isEmpty() && db.iemr("SELECT 1 FROM " + t + " LIMIT 1", Map.of()).isEmpty()) return null;
            Map<Integer, String> out = new HashMap<>();
            for (Map<String, Object> r : rows) out.put(Num.i(r.get("van")), String.valueOf(r.get("at")));
            return out;
        });
        if (nightly != null) return nightly;
        // the APIs read only db_reporting: before a run has filled it, no sync time is known
        if (db.readsReporting()) return Map.of();
        Map<String, String> merged = cache.once("sync-van:" + vans, SYNC_TTL_MS, TIMES, () -> {
            List<Source> sources = sources();
            List<Supplier<Object>> jobs = new ArrayList<>();
            for (Source s : sources) jobs.add(() -> maxPerVan(s, vans));
            Map<String, String> best = new HashMap<>();
            for (Object r : Par.all(jobs.toArray(new Supplier[0]))) {
                ((Map<String, String>) r).forEach((k, v) -> keepNewest(best, k, v));
            }
            return best;
        });
        Map<Integer, String> out = new HashMap<>();
        if (merged != null) merged.forEach((k, v) -> out.put(Integer.valueOf(k), v));
        return out;
    }

    private Map<String, String> maxPerVan(Source s, Set<Integer> vans) {
        Map<String, Object> params = new LinkedHashMap<>();
        String at = s.syncedExpr();
        String sql = "SELECT t.`" + s.van() + "` van, DATE_FORMAT(MAX(" + at + "), '%Y-%m-%d %H:%i:%s') at\n"
                + "FROM `" + s.schema() + "`.`" + s.table() + "` t\n"
                + "WHERE t.`" + s.van() + "` IN (" + vanList(vans, params) + ") AND " + at + " IS NOT NULL\n"
                + "GROUP BY t.`" + s.van() + "`";
        Map<String, String> m = new HashMap<>();
        for (Map<String, Object> r : NativeQueryRepository.checked("sync.byVan", () -> db.iemr(sql, params))) {
            keepNewest(m, String.valueOf(Num.i(r.get("van"))), r.get("at"));
        }
        return m;
    }

    /**
     * What Fleet Management knows about each van's laptop (db_fleet.device + device_sync): rows
     * waiting to upload, rows central rejected, the laptop's own last sync and last heartbeat.
     * Empty when db_fleet is not on this server. Fleet stores UTC.
     */
    public Map<Integer, Map<String, Object>> fleetByVan(Set<Integer> vans) {
        if (vans.isEmpty()) return Map.of();
        Map<String, Map<String, Object>> rows = cache.once("sync-fleet:" + vans, SYNC_TTL_MS, FLEET, () -> {
            Map<String, Map<String, Object>> out = new HashMap<>();
            boolean present = !NativeQueryRepository.checked("sync.fleetPresent", () -> db.iemr(
                    "SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA = :db AND TABLE_NAME = 'device_sync' LIMIT 1",
                    Map.of("db", fleetDb))).isEmpty();
            if (!present) return out;
            Map<String, Object> params = new LinkedHashMap<>();
            String sql = "SELECT d.van_id van, ds.pending_rows pending, ds.failed_rows failed,\n"
                    + "       DATE_FORMAT(ds.oldest_pending_at, '%Y-%m-%d %H:%i:%s') oldestPending,\n"
                    + "       DATE_FORMAT(ds.last_synced_at, '%Y-%m-%d %H:%i:%s') laptopLastSynced,\n"
                    + "       DATE_FORMAT(d.last_seen_at, '%Y-%m-%d %H:%i:%s') lastSeen\n"
                    + "FROM `" + fleetDb + "`.device d\n"
                    + "LEFT JOIN `" + fleetDb + "`.device_sync ds ON ds.device_id = d.device_id\n"
                    + "WHERE d.status = 'active' AND d.van_id IN (" + vanList(vans, params) + ")";
            for (Map<String, Object> r : NativeQueryRepository.checked("sync.fleet", () -> db.iemr(sql, params))) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("pendingRows", r.get("pending") == null ? null : Num.l(r.get("pending")));
                m.put("failedRows", r.get("failed") == null ? null : Num.l(r.get("failed")));
                m.put("oldestPendingAtUtc", iso(r.get("oldestPending")));
                m.put("laptopLastSyncedAtUtc", iso(r.get("laptopLastSynced")));
                m.put("laptopLastSeenAtUtc", iso(r.get("lastSeen")));
                out.put(String.valueOf(Num.i(r.get("van"))), m);
            }
            return out;
        });
        Map<Integer, Map<String, Object>> out = new HashMap<>();
        if (rows != null) rows.forEach((k, v) -> out.put(Integer.valueOf(k), v));
        return out;
    }

    private static String iso(Object at) {
        return at == null ? null : String.valueOf(at).replace(' ', 'T');
    }

    private static String vanList(Set<Integer> vans, Map<String, Object> params) {
        List<String> ph = new ArrayList<>();
        int i = 0;
        for (Integer v : vans) {
            params.put("sv" + i, v);
            ph.add(":sv" + i++);
        }
        return String.join(",", ph);
    }

    /** Timestamps are "yyyy-MM-dd HH:mm:ss", so string order is time order. */
    static void keepNewest(Map<String, String> best, String key, Object at) {
        if (at == null) return;
        String t = String.valueOf(at);
        best.merge(key, t, (a, b) -> a.compareTo(b) >= 0 ? a : b);
    }
}
