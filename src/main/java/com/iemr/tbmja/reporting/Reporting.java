package com.iemr.tbmja.reporting;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.support.Log;
import com.iemr.tbmja.support.Num;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Read side of db_reporting (tables from AMRIT-DB's dbreporting migrations, filled nightly by {@link ReportingEtlJob}).
 *
 * <p>A service asks {@link #attempt} for its count: the APIs always read db_reporting, and answer 503
 * reporting-not-ready until its first run has succeeded. Only a hand-built instance ({@link #off}, tests)
 * returns null, so the service runs its live query. {@link #mapWhere} turns the dashboard
 * filters into conditions on {@code tbmja_fact_ben_map} that match {@code GeoService.permFilterSql} on the
 * live tables.</p>
 */
@Component
public class Reporting {

    private static final long STATUS_TTL_MS = 60_000;

    private final NativeQueryRepository db;
    private final AppProperties.Reporting cfg;

    /** started_at of the last successful run ("yyyy-MM-dd HH:mm:ss"), null when none. */
    private volatile String asOf;
    private volatile Map<String, Object> lastRun = Map.of();
    private volatile long checkedAt = 0;
    private volatile long warnAt = 0;

    public Reporting(NativeQueryRepository db, AppProperties props) {
        this.db = db;
        this.cfg = props.getReporting();
    }

    /** A switched-off instance, for code and tests that build services by hand. */
    public static Reporting off() {
        return new Reporting(null, new AppProperties());
    }

    /** Always true in the app; false only for {@link #off}. */
    public boolean enabled() {
        return db != null;
    }

    /** Fully qualified table name, e.g. db_reporting.tbmja_fact_ben_map. */
    public String table(String name) {
        return cfg.getSchema() + "." + name;
    }

    public String schema() {
        return cfg.getSchema();
    }

    /** True when the counts may be read from db_reporting. */
    public boolean ready() {
        if (!enabled()) return false;
        refreshIfStale();
        return asOf != null;
    }

    /** When the db_reporting data was taken, or null when it is not in use. */
    public String asOf() {
        return liveRun();
    }

    /** {@link #asOf}, for the checks here: which run the tables are from (asOf is the answers' own reading). */
    private String liveRun() {
        return ready() ? asOf : null;
    }

    /**
     * Runs {@code fast} against db_reporting. 503 reporting-not-ready when no run has succeeded yet; a failure is
     * logged as reporting.failed (with {@code where}) and rethrown, so the API answers 500 / 503. Returns null only
     * for a hand-built instance ({@link #off}, tests), whose caller then runs its live query.
     */
    public <T> T attempt(String where, Supplier<T> fast) {
        // a hand-built service (Reporting.off()): the caller reads the source tables
        if (!enabled()) return null;
        // no live fallback: the APIs read only db_reporting. Before its first run there is nothing to show.
        if (!ready()) throw new com.iemr.tbmja.web.PageSupport.ApiError(503, "reporting-not-ready");
        try {
            return fast.get();
        } catch (RuntimeException err) {
            Map<String, Object> f = new LinkedHashMap<>(Log.err(err));
            f.put("where", where);
            Log.warn("reporting.failed", f);
            throw err;
        }
    }

    /**
     * The db_iemr (identity false) or db_identity tables copied nightly to db_reporting as tbmja_src_<table>
     * (ReportingEtlSql.MIRRORS): the only source tables an API may name.
     */
    public static java.util.Set<String> mirrored(boolean identity) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (ReportingEtlSql.Mirror m : ReportingEtlSql.MIRRORS) if (m.identity() == identity) out.add(m.table());
        return out;
    }

    /**
     * Called by the job after a successful swap. Synchronized with {@link #refreshIfStale}: a refresh that read the
     * run log before this success finishes first, so it cannot overwrite the new timestamp with its stale result.
     */
    synchronized void markSuccess(String startedAt) {
        this.asOf = startedAt;
        this.checkedAt = System.currentTimeMillis();
    }

    /** Forces the next {@link #ready} to re-read tbmja_etl_run_log. */
    synchronized void invalidate() {
        this.checkedAt = 0;
    }

    private synchronized void refreshIfStale() {
        long now = System.currentTimeMillis();
        if (now - checkedAt < STATUS_TTL_MS) return;
        checkedAt = now;
        try {
            Map<String, Object> ok = db.first(
                    "SELECT DATE_FORMAT(MAX(started_at), '%Y-%m-%d %H:%i:%s') asOf FROM " + table("tbmja_etl_run_log")
                            + " WHERE status = 'SUCCESS'", Map.of());
            Object v = ok.get("asOf");
            asOf = v == null ? null : String.valueOf(v);
            Map<String, Object> last = db.first(
                    "SELECT id, trigger_type triggerType, status, host,"
                            + " DATE_FORMAT(started_at, '%Y-%m-%d %H:%i:%s') startedAt,"
                            + " DATE_FORMAT(finished_at, '%Y-%m-%d %H:%i:%s') finishedAt,"
                            + " duration_ms durationMs, error"
                            + " FROM " + table("tbmja_etl_run_log") + " ORDER BY id DESC LIMIT 1", Map.of());
            lastRun = last;
        } catch (RuntimeException err) {
            asOf = null;
            lastRun = Map.of();
            if (now - warnAt > 10 * 60_000) {
                warnAt = now;
                Log.warn("reporting.status_unavailable", Log.err(err));
            }
        }
    }

    /** For /api/health. */
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", enabled());
        boolean ready = ready();
        m.put("ready", ready);
        m.put("dataAsOf", ready ? asOf : null);
        m.put("schedule", ReportingEtlJob.CRON + " " + ReportingEtlJob.ZONE);
        m.put("lastRun", enabled() ? lastRun : null);
        return m;
    }

    // ---------------------------------------------------------------- filters

    /**
     * Conditions on tbmja_fact_ben_map alias {@code m}, starting with AND: the same rows
     * {@code GeoService.permFilterSql(F, "ad")} keeps on the live mapping + address join (not Assam,
     * village / PHI / TU / district / state or the role's states, camp team, camp windows). Adds the
     * filter params ({@code GeoService.filterParams}) to {@code params}. No date condition.
     */
    public String mapWhere(Filters F, String m, Map<String, Object> params) {
        params.putAll(GeoService.filterParams(F));
        if (F.denyGeo) return "AND 1 = 0";
        List<String> parts = new ArrayList<>();
        parts.add(m + ".is_assam = 0");
        String place = placeCond(F, m, params);
        if (place != null) parts.add(place);
        if (F.hasTeamLimit()) parts.add(ownerExists(m, GeoService.teamSql("o.van_id", F)));
        if (F.campWindows != null) {
            if (!F.campStatusDay.isEmpty()) {
                // registered by a matching camp's van, in its village, on one of its visit days
                parts.add(ownerExists(m, "AND " + campMatch(F, params, "o.van_id", m + ".village_id", "DATE(o.created_date)")));
            } else if (F.campWindows.isEmpty()) {
                parts.add("1 = 0");
            } else {
                parts.add(ownerExists(m, GeoService.campSql("o.van_id", m + ".village_id",
                        "o.created_date", F, visitDay("o.van_id", m + ".village_id", "o.created_date"))));
            }
        }
        return "AND " + String.join(" AND ", parts);
    }

    // ---------------------------------------------------------------- dateBasis (screening / registration date)

    /** F asks for the registration date (dateBasis=registration) and has a date range. */
    public static boolean byRegistration(Filters F) {
        return Filters.REGISTRATION.equals(F.dateBasis) && F.dated();
    }

    /** F asks for the screening date (dateBasis=screening) and has a date range. */
    public static boolean byScreening(Filters F) {
        return Filters.SCREENING.equals(F.dateBasis) && F.dated();
    }

    /**
     * The date condition of a query that filters on a screening date column: as before, or "" when F is by
     * registration date (the query then adds {@link #regDate} on its mapping row instead).
     */
    public static String screenDate(String col, Filters F) {
        return byRegistration(F) ? "" : GeoService.dateSql(col, F);
    }

    /** "AND m.created_date in the period" when F is by registration date, else "" (mapping alias {@code m}). */
    public static String regDate(String m, Filters F) {
        return byRegistration(F) ? GeoService.dateSql(m + ".created_date", F) : "";
    }

    /**
     * The date condition of a query that filters on the registration date (mapping alias {@code m}): as before,
     * or, when F is by screening date, "the person has a live TB screening row in the period". tbmja_fact_tb_screen
     * holds only live rows (the ETL keeps deleted = 0 or NULL), so no del0 check: del0 is 0 for deleted = NULL rows,
     * which are live, and the grouped list path accepts them too.
     */
    public String regOrScreenDate(String m, Filters F) {
        if (!byScreening(F)) return GeoService.dateSql(m + ".created_date", F);
        return "AND EXISTS (SELECT 1 FROM " + table("tbmja_fact_tb_screen") + " ds WHERE ds.ben_reg_id = " + m
                + ".ben_reg_id " + GeoService.dateSql("ds.visit_date", F) + ")";
    }

    /**
     * {@link #mapWhere} on a pre-computed table (tbmja_agg_reg_day, tbmja_agg_screen_day; alias a): area by its
     * id columns, team by its van set. Those tables hold no Assam rows. Null when the filters need the
     * per-person tables: a camp-window limit.
     */
    public String aggWhere(Filters F, String a, Map<String, Object> params) {
        if (F.campWindows != null) return null;
        if (!published(AGG_TABLES)) return null;
        return placeAndTeam(F, a, params);
    }

    /**
     * The pre-computed tables read with {@link #aggWhere}. Until the last successful nightly run has published them
     * all (after an upgrade they are missing, or empty while the first run builds them) their readers run the
     * per-person queries, which read that run's data.
     */
    static final List<String> AGG_TABLES = List.of("tbmja_agg_screen_day", "tbmja_agg_reg_day", "tbmja_agg_analysis",
            "tbmja_agg_matrix_day", "tbmja_agg_unscreened", "tbmja_agg_household_day", "tbmja_agg_screen_week");

    /**
     * {@link #aggWhere} on the pre-computed area tables (tbmja_agg_area_screen, tbmja_agg_area_reg; alias a), which
     * also hold the camp-status limit: a person has a row per camp day (ReportingProfileSql.campEvents), so without
     * a limit only their first (camp_first = 1) counts, and with one the row of their first day in a matching camp's
     * window. Null, so the caller runs its per-person query, until a successful nightly run has published these tables, or when
     * someone's camp days are on more than one van (they could then match two camps).
     */
    public String areaWhere(Filters F, String a, Map<String, Object> params) {
        AreaTables t = areaTables();
        if (!t.built() || (F.campWindows != null && t.multiVan())) return null;
        String where = placeAndTeam(F, a, params);
        if (F.campWindows == null) return where + " AND " + a + ".camp_first = 1";
        // campStatusDay: too many camps to list, matched in SQL (campWindows is then left empty)
        if (F.campStatusDay.isEmpty() && F.campWindows.isEmpty()) return "AND 1 = 0";
        if (!F.campStatusDay.isEmpty()) {
            // the person's first day in a matching camp: a visit day of it, their previous camp day before its first
            // in the period. Here everyone's camp days are on one van in their own village (else this returned null),
            // so all of them are that camp's visit days: "before its first in the period" is "before from".
            String match = campMatch(F, params, a + ".camp_van", a + ".village_id", a + ".camp_day");
            Filters scope = F.campScope == null ? F : F.campScope;
            String first = scope.from.isEmpty() ? a + ".camp_prev IS NULL" : "(" + a + ".camp_prev IS NULL OR " + a + ".camp_prev < :cw_from)";
            return where + " AND " + match + " AND " + first;
        }
        List<String> ors = new ArrayList<>();
        for (int i = 0; i < F.campWindows.size(); i++) {
            ors.add("(" + a + ".camp_van = :cv" + i + " AND " + a + ".village_id = :cvl" + i
                    + " AND " + a + ".camp_day >= :cs" + i + " AND " + a + ".camp_day < DATE_ADD(:ce" + i + ", INTERVAL 1 DAY)"
                    + " AND (" + a + ".camp_prev IS NULL OR " + a + ".camp_prev < :cs" + i + "))");
        }
        return where + " AND (" + String.join("\n    OR ", ors) + ")";
    }

    /**
     * True when van {@code van} visited village {@code village} on day {@code day} in a camp F's campStatus keeps,
     * decided in SQL instead of one parameter set per camp. A camp is one van in one village with visits in the camp
     * scope (area, user states, team, dates: F.campScope, as CampService lists camps from tbmja_agg_camp_day); its
     * status is CampStatus.derive's: ONGOING when its last visit in the period is on or after F.campStatusDay, i.e. it
     * has a visit in the period on or after that day, else CONDUCTED. Its first and last day are not needed: a visit
     * day of the camp in the period is always between them.
     */
    String campMatch(Filters F, Map<String, Object> params, String van, String village, String day) {
        Filters scope = F.campScope == null ? F : F.campScope;
        // the camp scope's own parameters, renamed cw_*: they may differ from the query's (other dates or team)
        Map<String, Object> own = GeoService.filterParams(scope);
        String from = com.iemr.tbmja.service.CampService.aggFromWhere(scope, own, table("tbmja_agg_camp_day"));
        for (Map.Entry<String, Object> e : own.entrySet()) {
            from = from.replaceAll(":" + java.util.regex.Pattern.quote(e.getKey()) + "\\b", ":cw_" + e.getKey());
            params.put("cw_" + e.getKey(), e.getValue());
        }
        String sql = "EXISTS (SELECT 1 " + from + "\n  AND c.van_id = " + van + " AND c.village_id = " + village
                + " AND c.day = " + day + ")";
        java.util.Set<com.iemr.tbmja.dto.CampStatus> wanted = com.iemr.tbmja.dto.CampStatus.parseList(F.campStatus);
        if (wanted == null || wanted.size() != 1) return sql;
        params.put("cwDay", F.campStatusDay);
        String late = "EXISTS (SELECT 1 FROM " + table("tbmja_agg_camp_day") + " cl WHERE cl.van_id = " + van
                + " AND cl.village_id = " + village + " AND cl.day >= :cwDay"
                + (scope.from.isEmpty() ? "" : " AND cl.day >= :cw_from")
                + (scope.to.isEmpty() ? "" : " AND cl.day < DATE_ADD(:cw_to, INTERVAL 1 DAY)") + ")";
        return sql + (wanted.contains(com.iemr.tbmja.dto.CampStatus.ONGOING) ? " AND " : " AND NOT ") + late;
    }

    /** Whether the area tables are built, and whether anyone's camp days are on more than one van. */
    record AreaTables(boolean built, boolean multiVan) { }

    /** The live run's {@link AreaTables}, with the run they belong to: one value, so they are read and set together. */
    record AreaCache(String run, AreaTables tables) { }

    private volatile AreaCache areaCache;

    /** {@link AreaTables} of the live run, read once per run. */
    AreaTables areaTables() {
        String run = liveRun();
        if (run == null) return new AreaTables(false, false);
        AreaCache known = areaCache;
        if (known != null && run.equals(known.run())) return known.tables();
        AreaTables t;
        try {
            boolean built = publishedCheck(run, ReportingProfileSql.AREA_TABLES);
            boolean multi = built && Num.l(db.first("SELECT COUNT(*) multi_van FROM (SELECT 1 FROM "
                    + table("tbmja_fact_camp_event") + " WHERE camp_multi = 1 LIMIT 1) x", Map.of()).get("multi_van")) > 0;
            t = new AreaTables(built, multi);
        } catch (RuntimeException err) {
            Log.warn("reporting.area_tables_unavailable", Log.err(err));
            return new AreaTables(false, false);
        }
        areaCache = new AreaCache(run, t);
        return t;
    }

    /** The live run's published sets of tables ({@link #published}), by "run|names"; only the live run's are kept. */
    private final Map<String, Boolean> publishedByRun = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * True when the live run (the last successful one, {@link #asOf}) built and swapped in every table of
     * {@code names}: its row counts (tbmja_etl_run_log.row_counts) hold their fill steps. A table the nightly run
     * creates by itself (ReportingProfileSql) exists, empty, from the moment a run starts until that run swaps it;
     * after an upgrade that is the first run, so its rows are not the live data until that run succeeds. A table a
     * successful run published may be empty: that is its data. Read once per run; false (not kept) when unreadable.
     */
    public boolean published(List<String> names) {
        String run = liveRun();
        if (run == null) return false;
        String key = run + "|" + String.join(",", names);
        Boolean known = publishedByRun.get(key);
        if (known != null) return known;
        boolean pub;
        try {
            pub = publishedCheck(run, names);
        } catch (RuntimeException err) {
            Log.warn("reporting.published_unavailable", Log.err(err));
            return false;
        }
        publishedByRun.keySet().removeIf(k -> !k.startsWith(run + "|"));
        publishedByRun.put(key, pub);
        return pub;
    }

    private boolean publishedCheck(String run, List<String> names) {
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> paths = new ArrayList<>();
        for (String n : names) {
            paths.add(":t" + params.size());
            params.put("t" + params.size(), "$.\"" + n + "\"");
        }
        Map<String, Object> r = db.first("SELECT COALESCE(JSON_CONTAINS_PATH(row_counts, 'all', " + String.join(", ", paths)
                + "), 0) tables_published\nFROM " + table("tbmja_etl_run_log")
                + "\nWHERE status = 'SUCCESS' AND started_at = (SELECT MAX(started_at) FROM " + table("tbmja_etl_run_log")
                + " WHERE status = 'SUCCESS')\nORDER BY id DESC LIMIT 1", params);
        return Num.l(r.get("tables_published")) > 0;
    }

    private String placeAndTeam(Filters F, String a, Map<String, Object> params) {
        params.putAll(GeoService.filterParams(F));
        if (F.denyGeo) return "AND 1 = 0";
        List<String> parts = new ArrayList<>();
        String place = placeCond(F, a, params);
        if (place != null) parts.add(place);
        if (F.hasTeamLimit()) {
            parts.add("EXISTS (SELECT 1 FROM " + table("tbmja_dim_vanset") + " vs WHERE vs.vanset_id = " + a + ".vanset_id "
                    + GeoService.teamSql("vs.van_id", F) + ")");
        }
        return parts.isEmpty() ? "" : "AND " + String.join(" AND ", parts);
    }

    /**
     * Age band of a birth date on a day, the screened matrix's buckets: 0 under 1, 1 1-5, 2 6-15, 3 16-30,
     * 4 31-60, 5 over 60, 9 no birth date (the analysis' 0-15 is bands 0 to 2).
     */
    /**
     * True (1) when an X-ray result is abnormal: suggestive or not suggestive of TB, as TbScreeningService.cxrClass
     * reads it ("TB Presumptive", "Positive", "Abnormal", "Abnormal but not TB Presumptive"); not normal / invalid.
     */
    public static String abnormalCxr(String col) {
        String l = "LOWER(TRIM(" + col + "))";
        return "(" + l + " NOT LIKE '%invalid%' AND (" + l + " LIKE 'abnormal%' OR " + l + " LIKE '%presumptive%' OR "
                + l + " LIKE '%non-tb%' OR " + l + " LIKE '%suggest%' OR " + l + " = 'positive'))";
    }

    public static String ageBand(String dob, String at) {
        String age = "TIMESTAMPDIFF(YEAR, " + dob + ", " + at + ")";
        return "CASE WHEN " + dob + " IS NULL THEN 9 WHEN " + age + " < 1 THEN 0 WHEN " + age + " <= 5 THEN 1 WHEN "
                + age + " <= 15 THEN 2 WHEN " + age + " <= 30 THEN 3 WHEN " + age + " <= 60 THEN 4 ELSE 5 END";
    }

    /** GeoService.villageIdCond on the pre-resolved columns: the deepest picked level wins. */
    static String placeCond(Filters F, String m, Map<String, Object> params) {
        if (!F.village.isEmpty()) return idEq(F.village, m + ".village_id", "village");
        if (!F.facility.isEmpty()) return idEq(F.facility, m + ".facility_id", "facility");
        if (!F.tu.isEmpty()) return idEq(F.tu, m + ".tu_id", "tu");
        if (!F.district.isEmpty()) return idEq(F.district, m + ".district_id", "district");
        if (!F.state.isEmpty()) return idEq(F.state, m + ".state_id", "state");
        if (F.hasScopeStates()) {
            List<String> ph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("vst" + i, F.scopeStates.get(i));
                ph.add(":vst" + i);
            }
            return m + ".state_id IN (" + String.join(",", ph) + ")";
        }
        return null;
    }

    private static String idEq(String picked, String col, String param) {
        return Num.posId(picked) == null ? "1 = 0" : col + " = :" + param;
    }

    /** GeoService.campSql's visit-day check on tbmja_agg_camp_day (one row per van, village and visit day). */
    public String visitDay(String vanCol, String villageCol, String dateCol) {
        return "EXISTS (SELECT 1 FROM " + table("tbmja_agg_camp_day") + " cvd WHERE cvd.van_id = " + vanCol
                + " AND cvd.village_id = " + villageCol + " AND cvd.day = DATE(" + dateCol + "))";
    }

    private String ownerExists(String m, String extra) {
        return "EXISTS (SELECT 1 FROM " + table("tbmja_fact_addr_owner") + " o WHERE o.address_id = " + m + ".address_id " + extra + ")";
    }
}
