package com.iemr.tbmja.service;

import com.iemr.tbmja.support.IdentityKeys;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.dto.Camp;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Location coverage for the selected scope (GET /api/dashboard/geo): how many states, districts,
 * TUs, PHIs, villages and camp teams there are, and how many of them were active.
 *
 * <ul>
 *   <li><b>Total</b>: valid (not deleted) rows of the Nikshay location masters
 *       ({@code db_iemr.m_nikshay_state / _district / _tu / _facility / _village}) inside the programme's
 *       geography ({@link ProgramGeography}: the listed states, districts and TUs, and every PHI and village
 *       under those TUs) and the user's drill-down. Camp teams: vans with any visit in the area, plus a
 *       Camp Team Lead's own teams.</li>
 *   <li><b>Active</b>: of those, the ones with at least one camp (visits by a van) whose days
 *       overlap the date range (default: the last 30 days).</li>
 *   <li><b>Inactive</b> = total - active. It depends on the dates: a village with a camp in August
 *       is active for Jul-Sep and inactive for Oct-Dec.</li>
 * </ul>
 */
@Service
public class CoverageService {

    /** One location level: key, label, master table, alias, id column, parent join. */
    private record Level(String key, String label, String table, String alias, String idCol, String parentJoin) {
        String col() {
            return alias + "." + idCol;
        }
    }

    private static final List<Level> LEVELS = List.of(
            new Level("state", "States", "m_nikshay_state", "n", "NikshayStateID", null),
            new Level("district", "Districts", "m_nikshay_district", "d", "NikshayDistrictID", "n.NikshayStateID = d.NikshayStateID"),
            new Level("tu", "Blocks / TUs", "m_nikshay_tu", "t", "NikshayTUID", "d.NikshayDistrictID = t.NikshayDistrictID"),
            new Level("facility", "PHIs", "m_nikshay_facility", "f", "NikshayFacilityID", "t.NikshayTUID = f.NikshayTUID"),
            new Level("village", "Villages", "m_nikshay_village", "v", "NikshayVillageID", "f.NikshayFacilityID = v.NikshayFacilityID"));

    private final NativeQueryRepository db;
    private final CampService camps;
    private final DashCache cache;
    private final Reporting reporting;
    private final ProgramGeography program;

    public CoverageService(NativeQueryRepository db, CampService camps, DashCache cache) {
        this(db, camps, cache, Reporting.off(), ProgramGeography.all());
    }

    public CoverageService(NativeQueryRepository db, CampService camps, DashCache cache, Reporting reporting) {
        this(db, camps, cache, reporting, ProgramGeography.all());
    }

    @Autowired
    public CoverageService(NativeQueryRepository db, CampService camps, DashCache cache, Reporting reporting,
                           ProgramGeography program) {
        this.db = db;
        this.camps = camps;
        this.cache = cache;
        this.reporting = reporting;
        this.program = program;
    }

    public Map<String, Object> coverage(Filters F) {
        List<Camp> active = camps.activeCamps(F);
        List<Camp> inArea = camps.campsInArea(F);
        Map<String, Object> levels = cache.filterMap("coverage:" + activeKey(active), F, () -> {
            if (F.denyGeo) {
                Map<String, Object> zero = new LinkedHashMap<>();
                for (Level lv : LEVELS) zero.put(lv.key, List.of(0L, 0L));
                return zero;
            }
            // db_reporting: every level in one statement, so a nightly swap cannot fall between two levels
            List<Object> r = reporting.attempt("coverage.agg", () -> countAllReporting(F));
            if (r == null) {
                List<java.util.function.Supplier<Object>> jobs = new ArrayList<>();
                for (int i = 0; i < LEVELS.size(); i++) {
                    int depth = i;
                    Level lv = LEVELS.get(i);
                    Set<Integer> ids = activeIds(active, lv.key);
                    jobs.add(() -> countLevel(depth, F, ids));
                }
                r = Par.all(jobs.toArray(new java.util.function.Supplier[0]));
            }
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 0; i < LEVELS.size(); i++) m.put(LEVELS.get(i).key, r.get(i));
            return m;
        });

        List<Map<String, Object>> out = new ArrayList<>();
        for (Level lv : LEVELS) {
            List<?> pair = (List<?>) levels.get(lv.key);
            out.add(level(lv.key, lv.label, Num.l(pair.get(0)), Num.l(pair.get(1))));
        }
        Set<Integer> teams = teamSet(F, inArea);
        Set<Integer> activeTeams = new LinkedHashSet<>();
        for (Camp c : active) if (teams.contains(c.getVanId())) activeTeams.add(c.getVanId());
        out.add(level("team", "Camp teams", F.denyGeo ? 0 : teams.size(), F.denyGeo ? 0 : activeTeams.size()));

        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("active", "At least one camp (a van recording visits, i_ben_flow_outreach) in the date range");
        rule.put("statuses", List.of("CONDUCTED", "ONGOING"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("scope", selected(F));
        body.put("period", CampService.period(F));
        body.put("dataAsOf", camps.dataAsOf(F));
        // null, as before the counts were read from db_reporting: the run time is read apart from the counts,
        // so a nightly swap between the two reads could pair one run's time with the next run's counts
        body.put("reportingAsOf", null);
        body.put("rule", rule);
        body.put("summary", summary(out, F));
        body.put("levels", out);
        return body;
    }

    /** Summary keys, in level order (state..village, team). */
    private static final String[] SUMMARY_KEYS = {"states", "districts", "blocks", "phis", "villages", "campTeams"};

    /** Deepest picked geography level (0 state .. 4 village), or -1 when nothing is picked. */
    static int deepestPick(Filters F) {
        String[] picks = {F.state, F.district, F.tu, F.facility, F.village};
        int deepest = -1;
        for (int i = 0; i < picks.length; i++) if (!picks[i].isEmpty()) deepest = i;
        return deepest;
    }

    /** The selected area: deepest picked level and its id ("national" when none). */
    private static Map<String, Object> selected(Filters F) {
        int d = deepestPick(F);
        String[] picks = {F.state, F.district, F.tu, F.facility, F.village};
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", d < 0 ? "national" : LEVELS.get(d).key);
        m.put("id", d < 0 ? null : picks[d]);
        m.put("team", F.team.isEmpty() ? null : F.team);
        return m;
    }

    /**
     * {"blocks":{"total":4,"active":3,"inactive":1}, ...}: only the levels below the selected area
     * (a district view lists blocks, PHIs, villages and camp teams); camp teams are always listed.
     */
    static Map<String, Object> summary(List<Map<String, Object>> levels, Filters F) {
        int d = deepestPick(F);
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < levels.size(); i++) {
            boolean team = i == levels.size() - 1;
            if (!team && i <= d) continue;
            Map<String, Object> lv = levels.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("total", lv.get("tot"));
            m.put("active", lv.get("act"));
            m.put("inactive", lv.get("inactive"));
            out.put(SUMMARY_KEYS[i], m);
        }
        return out;
    }

    /** Ids at a level from the active camps (a camp counts for its own area and every parent). */
    static Set<Integer> activeIds(Collection<Camp> active, String level) {
        Function<Camp, Integer> get = switch (level) {
            case "state" -> Camp::getStateId;
            case "district" -> Camp::getDistrictId;
            case "tu" -> Camp::getTuId;
            case "facility" -> Camp::getFacilityId;
            case "village" -> Camp::getVillageId;
            default -> throw new IllegalArgumentException(level);
        };
        Set<Integer> ids = new LinkedHashSet<>();
        for (Camp c : active) {
            Integer id = get.apply(c);
            if (id != null) ids.add(id);
        }
        return ids;
    }

    private static String activeKey(List<Camp> active) {
        List<String> ids = new ArrayList<>();
        for (Camp c : active) ids.add(c.getId() + ":" + c.getEndDate());
        return Integer.toHexString(ids.hashCode());
    }

    /**
     * [total, active] per level (state .. village) from db_reporting: tbmja_dim_geo_level joined to the period's
     * camps in tbmja_agg_camp_day (no master joins), all levels in ONE statement ({@link #aggCountAllSql}).
     */
    private List<Object> countAllReporting(Filters F) {
        Filters key = F.copy();
        key.campWindows = null;
        key.campStatus = "";
        Map<String, Object> p = GeoService.filterParams(key);
        String sql = aggCountAllSql(key, p, reporting.table("tbmja_dim_geo_level"), camps.aggFromWhere(key, p));
        Map<Integer, Map<String, Object>> byLevel = new java.util.HashMap<>();
        for (Map<String, Object> row : db.iemr(sql, p)) byLevel.put((int) Num.l(row.get("lvl")), row);
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < LEVELS.size(); i++) {
            Map<String, Object> row = byLevel.getOrDefault(i, Map.of());
            out.add(List.of(Num.l(row.get("tot")), Num.l(row.get("act"))));
        }
        return out;
    }

    /**
     * Every level's {@link #aggCountSql} in one statement (UNION ALL, column lvl = depth): a statement holds its
     * tables until it ends, so the nightly RENAME cannot fall between two levels.
     */
    static String aggCountAllSql(Filters F, Map<String, Object> params, String geoTable, String campFromWhere) {
        List<String> parts = new ArrayList<>();
        for (int depth = 0; depth < GEO_COLS.length; depth++) {
            parts.add("SELECT " + depth + " lvl, t.tot, t.act FROM (\n"
                    + aggCountSql(depth, F, params, geoTable, campFromWhere) + "\n) t");
        }
        return String.join("\nUNION ALL\n", parts) + "\nORDER BY lvl";
    }

    /**
     * [total, active] for one level from the master tables: master rows in the programme's geography and the
     * drill-down, and those among the active ids (used when db_reporting cannot answer).
     */
    private List<Long> countLevel(int depth, Filters F, Set<Integer> activeIds) {
        Map<String, Object> params = new LinkedHashMap<>();
        String sql = countSql(depth, F, program, activeIds, params, db.iemrDb());
        Map<String, Object> row = NativeQueryRepository.checked("coverage." + LEVELS.get(depth).key, () -> {
            List<Map<String, Object>> rows = db.iemr(sql, params);
            return rows.isEmpty() ? Map.<String, Object>of() : rows.get(0);
        });
        return List.of(Num.l(row.get("tot")), Num.l(row.get("act")));
    }

    /** tbmja_dim_geo_level / tbmja_agg_camp_day id columns, by level (0 state .. 4 village). */
    private static final String[] GEO_COLS = {"state_id", "district_id", "tu_id", "facility_id", "village_id"};

    /**
     * {@link #countSql} on db_reporting: tbmja_dim_geo_level holds the rows of "level JOIN parents WHERE all
     * live AND programme scope" per level, so the total needs no join; active = those with a camp row of
     * {@code campFromWhere} (CampService.aggFromWhere: area, user states, team and dates).
     */
    static String aggCountSql(int depth, Filters F, Map<String, Object> params, String geoTable, String campFromWhere) {
        String[] picks = {F.state, F.district, F.tu, F.facility, F.village};
        List<String> where = new ArrayList<>();
        where.add("g.level = " + depth);
        for (int i = 0; i <= depth; i++) {
            if (picks[i].isEmpty()) continue;
            Long id = Num.posId(picks[i]);
            if (id == null) return "SELECT 0 tot, 0 act";
            params.put("pk" + i, id);
            where.add("g." + GEO_COLS[i] + " = :pk" + i);
        }
        String col = GEO_COLS[depth];
        return "SELECT COUNT(*) tot, COUNT(a." + col + ") act\n"
                + "FROM " + geoTable + " g\n"
                + "LEFT JOIN (SELECT DISTINCT c." + col + "\n" + campFromWhere + "\n) a ON a." + col + " = g." + col + "\n"
                + "WHERE " + String.join("\n  AND ", where);
    }


    /** SELECT COUNT(*) tot, active count FROM level JOIN parents WHERE alive, picks and scope. */
    static String countSql(int depth, Filters F, Set<Integer> activeIds, Map<String, Object> params, String iemr) {
        return countSql(depth, F, ProgramGeography.all(), activeIds, params, iemr);
    }

    /** As above, limited to the programme's geography. */
    static String countSql(int depth, Filters F, ProgramGeography program, Set<Integer> activeIds, Map<String, Object> params, String iemr) {
        Level self = LEVELS.get(depth);
        String base = baseSql(depth, F, program, params, iemr);
        if (base == null) return "SELECT 0 tot, 0 act";

        String act;
        if (activeIds.isEmpty()) {
            act = "0";
        } else {
            List<String> ph = new ArrayList<>();
            int k = 0;
            for (Integer id : activeIds) {
                params.put("ac" + k, id);
                ph.add(":ac" + k++);
            }
            act = "COALESCE(SUM(CASE WHEN " + self.col() + " IN (" + String.join(",", ph) + ") THEN 1 ELSE 0 END), 0)";
        }
        return "SELECT COUNT(*) tot, " + act + " act\n" + base;
    }

    /**
     * "FROM level JOIN parents WHERE alive AND picks AND scope", shared by the counts and the lists
     * so a list always holds exactly the rows its card counted. Null when a pick is not a valid id.
     */
    static String baseSql(int depth, Filters F, Map<String, Object> params, String iemr) {
        return baseSql(depth, F, ProgramGeography.all(), params, iemr);
    }

    /**
     * As above, limited to the programme's geography: a state or district must be listed; a TU, PHI or
     * village must sit under a listed TU (the joined t.NikshayTUID).
     */
    static String baseSql(int depth, Filters F, ProgramGeography program, Map<String, Object> params, String iemr) {
        Level self = LEVELS.get(depth);
        StringBuilder from = new StringBuilder("FROM " + iemr + "." + self.table + " " + self.alias);
        List<String> where = new ArrayList<>();
        where.add(GeoService.alive(self.alias));
        for (int i = depth - 1; i >= 0; i--) {
            Level p = LEVELS.get(i);
            from.append("\nJOIN ").append(iemr).append(".").append(p.table).append(" ").append(p.alias)
                    .append(" ON ").append(LEVELS.get(i + 1).parentJoin);
            where.add(GeoService.alive(p.alias));
        }
        String[] picks = {F.state, F.district, F.tu, F.facility, F.village};
        for (int i = 0; i <= depth; i++) {
            if (picks[i].isEmpty()) continue;
            Long id = Num.posId(picks[i]);
            if (id == null) return null;
            params.put("pk" + i, id);
            where.add(LEVELS.get(i).col() + " = :pk" + i);
        }
        String scope = program.levelCond(depth, "n.NikshayStateID", "d.NikshayDistrictID", "t.NikshayTUID");
        if (scope != null) where.add(scope);
        return from + "\nWHERE " + String.join("\n  AND ", where);
    }

    /** Camp teams of the area: teams with any camp there, a Camp Team Lead's own teams, or the picked team. */
    static Set<Integer> teamSet(Filters F, List<Camp> inArea) {
        Set<Integer> teams = new LinkedHashSet<>();
        for (Camp c : inArea) teams.add(c.getVanId());
        if (F.scopeTeams != null) teams.addAll(F.scopeTeams);
        Long picked = Num.posId(F.team);
        if (picked != null) {
            teams.clear();
            teams.add(picked.intValue());
        }
        return teams;
    }

    // ---------------------------------------------------------------- card lists

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 500;
    /** Deepest row a page number may start at; past it the client must use the cursor. */
    public static final int MAX_OFFSET = 10_000;
    private static final String[] NAME_COLS = {"n.StateName", "d.DistrictName", "t.TUName", "f.FacilityName", "v.VillageName"};
    private static final String[] ID_KEYS = {"stateId", "districtId", "tuId", "facilityId", "villageId"};
    private static final String[] NAME_KEYS = {"stateName", "districtName", "tuName", "facilityName", "villageName"};
    private static final String[] QUERY_KEYS = {"state", "district", "tu", "facility", "village"};
    private static final com.fasterxml.jackson.core.type.TypeReference<Long> LONG = new com.fasterxml.jackson.core.type.TypeReference<>() { };

    /**
     * How to page a list. Two modes:
     * <ul>
     *   <li><b>Cursor</b> ({@code after} = the {@code nextCursor} of the previous page): fast at any
     *       depth, the way to walk lakhs of rows.</li>
     *   <li><b>Page number</b> ({@code page}, 1-based): for jumping to a page; limited to the first
     *       {@link #MAX_OFFSET} rows.</li>
     * </ul>
     * {@code sort} is "name" (A to Z, default) or "id" (fastest on very large lists).
     */
    public record Paging(int pageSize, int page, String after, String sort) {
        public static Paging of(String pageSize, String page, String after, String sort) {
            int size = pageSize == null || pageSize.isBlank() ? DEFAULT_PAGE_SIZE : Num.i(pageSize);
            if (size < 1 || size > MAX_PAGE_SIZE) throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-page-size");
            int pg = page == null || page.isBlank() ? 1 : Num.i(page);
            if (pg < 1) throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-page");
            String s = sort == null || sort.isBlank() ? "name" : sort.trim().toLowerCase(Locale.ROOT);
            if (!s.equals("name") && !s.equals("id")) throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-sort");
            String a = after == null || after.isBlank() ? null : after.trim();
            if (a == null && (long) (pg - 1) * size > MAX_OFFSET) {
                throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "page-too-deep");
            }
            return new Paging(size, pg, a, s);
        }

        public static Paging firstPage() {
            return new Paging(DEFAULT_PAGE_SIZE, 1, null, "name");
        }
    }

    /** Position after a row: sort, name and id, base64url-encoded so clients treat it as opaque. */
    record Cursor(String sort, String name, int id) {
        String encode() {
            String raw = sort + "\u0000" + (name == null ? "" : name) + "\u0000" + id;
            return java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        static Cursor decode(String token, String sort) {
            try {
                String raw = new String(java.util.Base64.getUrlDecoder().decode(token), java.nio.charset.StandardCharsets.UTF_8);
                String[] p = raw.split("\u0000", -1);
                if (p.length != 3 || !p[0].equals(sort)) throw new IllegalArgumentException();
                return new Cursor(p[0], p[1], Integer.parseInt(p[2]));
            } catch (IllegalArgumentException e) {
                throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-cursor");
            }
        }
    }

    /** One page of rows: total count, the rows, and the cursor for the next page (null at the end). */
    record PageOf(long count, List<Map<String, Object>> rows, String nextCursor) { }

    /**
     * GET /api/dashboard/geo/list: the rows behind one card number, e.g. level=village&status=inactive.
     * Uses the same SQL and the same active camps as {@link #coverage}, so {@code count} equals
     * the card's number (when no {@code q} search is given).
     */
    public Map<String, Object> list(Filters F, String levelRaw, String statusRaw, String q, Paging paging) {
        String level = normalizeLevel(levelRaw);
        int depth = level.equals("team") ? LEVELS.size() : indexOf(level);
        if (depth < 0) throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-level");
        String status = statusRaw == null || statusRaw.isBlank() ? "total" : statusRaw.trim().toLowerCase(Locale.ROOT);
        if (!List.of("total", "active", "inactive").contains(status)) {
            throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-status");
        }
        Paging pg = paging == null ? Paging.firstPage() : paging;
        Cursor after = pg.after() == null ? null : Cursor.decode(pg.after(), pg.sort());
        String needle = q == null ? "" : q.trim();

        List<CampService.CampView> views = camps.campViews(F);
        List<Camp> allTime = camps.campsInArea(F);
        List<Camp> active = new ArrayList<>();
        for (CampService.CampView v : views) if (isActive(v.status())) active.add(v.camp());

        PageOf result;
        if (F.denyGeo) {
            result = new PageOf(0, new ArrayList<>(), null);
        } else if (depth == LEVELS.size()) {
            Set<Integer> all = teamSet(F, camps.campsInArea(F));
            Set<Integer> act = new LinkedHashSet<>();
            for (Camp c : active) if (all.contains(c.getVanId())) act.add(c.getVanId());
            result = pageInMemory(teamRows(all, act, status, needle, views, allTime, F), pg, after);
        } else {
            result = locationRows(depth, F, activeIds(active, level), status, needle, pg, after, views, allTime);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("level", level);
        body.put("status", status);
        body.put("scope", selected(F));
        body.put("period", CampService.period(F));
        body.put("count", result.count);
        Map<String, Object> paging2 = new LinkedHashMap<>();
        paging2.put("mode", after != null ? "cursor" : "page");
        paging2.put("sort", pg.sort());
        paging2.put("pageSize", pg.pageSize());
        paging2.put("page", after != null ? null : pg.page());
        paging2.put("pages", (result.count + pg.pageSize() - 1) / pg.pageSize());
        paging2.put("returned", result.rows.size());
        paging2.put("hasMore", result.nextCursor != null);
        paging2.put("nextCursor", result.nextCursor);
        body.put("paging", paging2);
        body.put("rows", result.rows);
        return body;
    }

    /** Most rows one export holds: a longer list is cut to its first rows (by name), and the file says so. */
    public static final int EXPORT_MAX = com.iemr.tbmja.web.Export.MAX_ROWS;

    /**
     * The rows of a card list for export (DB-10), walked page by page with the cursor so huge lists never use
     * OFFSET, up to the first {@link #EXPORT_MAX} rows sorted by name. Adds {@code total} (rows in the whole list)
     * {@code totalExact} (false when total is an estimate) and {@code truncated} (the list is longer than the rows returned).
     */
    public Map<String, Object> listAll(Filters F, String level, String status, String q) {
        return walk(after -> list(F, level, status, q, Paging.of(String.valueOf(MAX_PAGE_SIZE), "1", after, "name")), EXPORT_MAX);
    }

    /**
     * Reads pages from {@code pageAfter} (null = first page, then each page's paging.nextCursor) until the list
     * ends or {@code max} rows are read. The first page's keys are kept, its paging dropped; rows = the rows read,
     * truncated = rows were left over, total = the rows read when the list was read to its end (the count may be
     * cached, so older than the pages), else the list's count, at least the rows read plus one (a lower bound);
     * totalExact = total is the exact size (the list was read to its end), false when it is that estimate.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> walk(java.util.function.Function<String, Map<String, Object>> pageAfter, int max) {
        List<Map<String, Object>> all = new ArrayList<>();
        String after = null;
        Map<String, Object> first = null;
        boolean truncated = false;
        do {
            Map<String, Object> page = pageAfter.apply(after);
            if (first == null) first = page;
            List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("rows");
            if (rows == null) rows = List.of();
            Object paging = page.get("paging");
            after = paging instanceof Map<?, ?> pm ? (String) pm.get("nextCursor") : null;
            int room = max - all.size();
            if (rows.size() >= room) {
                // the cap is reached: the list is cut when this page or a next one has more
                all.addAll(rows.subList(0, room));
                truncated = rows.size() > room || after != null;
                break;
            }
            all.addAll(rows);
        } while (after != null);
        Map<String, Object> out = new LinkedHashMap<>(first);
        out.remove("paging");
        out.put("rows", all);
        long count = com.iemr.tbmja.support.Num.l(first.get("count"));
        // read to the end: the rows decide; cut: the count, but never below the rows read plus the one left over
        out.put("total", !truncated ? all.size() : Math.max(count, all.size() + 1L));
        // cut, the total comes from the (possibly cached) count: an estimate, not the whole list's exact size
        out.put("totalExact", !truncated);
        out.put("truncated", truncated);
        return out;
    }

    /** Export columns for a card list: parents first, then camp and screened figures. */
    public static List<com.iemr.tbmja.web.Export.Column> exportColumns(String level) {
        List<com.iemr.tbmja.web.Export.Column> cols = new ArrayList<>();
        cols.add(new com.iemr.tbmja.web.Export.Column("ID", "id"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Name", "name"));
        String lv = normalizeLevel(level);
        int depth = lv.equals("team") ? -1 : indexOf(lv);
        String[] parentHeaders = {"State", "District", "Block / TU", "PHI"};
        for (int i = 0; i < depth && i < parentHeaders.length; i++) {
            cols.add(new com.iemr.tbmja.web.Export.Column(parentHeaders[i], NAME_KEYS[i]));
        }
        cols.add(new com.iemr.tbmja.web.Export.Column("Active", "active"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Camp status", "campStatusLabel"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Camp start", "campStartDate"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Camp end", "campEndDate"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Last camp", "lastCampDate"));
        cols.add(new com.iemr.tbmja.web.Export.Column("Visit days in period", "visitDaysInPeriod"));
        cols.add(new com.iemr.tbmja.web.Export.Column("People seen in period", "peopleInPeriod"));
        if (depth >= 0) cols.add(new com.iemr.tbmja.web.Export.Column("Screened (1.0)", "screened"));
        if (depth < 0) cols.add(new com.iemr.tbmja.web.Export.Column("Villages in period", "villagesInPeriod"));
        return cols;
    }

    static String normalizeLevel(String raw) {
        String k = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (k) {
            case "states" -> "state";
            case "districts" -> "district";
            case "block", "blocks", "tus" -> "tu";
            case "phi", "phis", "facilities" -> "facility";
            case "villages" -> "village";
            case "teams", "campteams", "camp_teams", "campteam" -> "team";
            default -> k;
        };
    }

    private static int indexOf(String level) {
        for (int i = 0; i < LEVELS.size(); i++) if (LEVELS.get(i).key.equals(level)) return i;
        return -1;
    }

    private static boolean isActive(com.iemr.tbmja.dto.CampStatus s) {
        return s == com.iemr.tbmja.dto.CampStatus.CONDUCTED || s == com.iemr.tbmja.dto.CampStatus.ONGOING;
    }

    /**
     * One page of a location level, all in SQL. The count is cached (it is the expensive part on a
     * national list and does not change between pages); the page uses keyset paging after a cursor
     * ({@code WHERE (name, id) > (last name, last id)}), so page 5,000 costs the same as page 1.
     */
    private PageOf locationRows(int depth, Filters F, Set<Integer> activeIds, String status, String needle,
                                Paging pg, Cursor after, List<CampService.CampView> views, List<Camp> allTime) {
        Level self = LEVELS.get(depth);
        Map<String, Object> params = new LinkedHashMap<>();
        String base = baseSql(depth, F, program, params, db.iemrDb());
        if (base == null || ("active".equals(status) && activeIds.isEmpty())) return new PageOf(0, new ArrayList<>(), null);
        StringBuilder extra = new StringBuilder();
        if (!"total".equals(status) && !activeIds.isEmpty()) {
            List<String> ph = new ArrayList<>();
            int k = 0;
            for (Integer id : activeIds) {
                params.put("ac" + k, id);
                ph.add(":ac" + k++);
            }
            extra.append("\n  AND ").append(self.col()).append("active".equals(status) ? " IN (" : " NOT IN (")
                    .append(String.join(",", ph)).append(")");
        }
        if (!needle.isEmpty()) {
            params.put("qq", "%" + needle.replaceAll("[%_\\\\]", "") + "%");
            extra.append("\n  AND ").append(NAME_COLS[depth]).append(" LIKE :qq");
        }
        String where = base + extra;
        String countKey = "geo-list-count:" + F.cacheKey(self.key + "|" + status + "|" + needle + "|"
                + Integer.toHexString(activeIds.hashCode()) + "|" + Integer.toHexString(where.hashCode()));
        Long counted = cache.once(countKey, cache.dashTtlMs(), LONG, () -> NativeQueryRepository.checked("coverage.list.count", () -> {
            List<Map<String, Object>> r = db.iemr("SELECT COUNT(*) n\n" + where, params);
            return r.isEmpty() ? 0L : Num.l(r.get(0).get("n"));
        }));
        long count = counted == null ? 0L : counted;

        String nameExpr = "COALESCE(" + NAME_COLS[depth] + ", '')";
        Map<String, Object> pageParams = new LinkedHashMap<>(params);
        String keyset = "";
        if (after != null) {
            pageParams.put("ai", after.id());
            if (pg.sort().equals("id")) {
                keyset = "\n  AND " + self.col() + " > :ai";
            } else {
                pageParams.put("an", after.name());
                keyset = "\n  AND (" + nameExpr + " > :an OR (" + nameExpr + " = :an AND " + self.col() + " > :ai))";
            }
        }
        List<String> cols = new ArrayList<>();
        for (int i = 0; i <= depth; i++) {
            cols.add(LEVELS.get(i).col() + " " + ID_KEYS[i]);
            cols.add(NAME_COLS[i] + " " + NAME_KEYS[i]);
        }
        String order = pg.sort().equals("id") ? self.col() : nameExpr + ", " + self.col();
        // One extra row tells whether another page exists.
        String sql = "SELECT " + String.join(", ", cols) + "\n" + where + keyset
                + "\nORDER BY " + order
                + "\nLIMIT " + (pg.pageSize() + 1)
                + (after == null ? " OFFSET " + (long) (pg.page() - 1) * pg.pageSize() : "");
        List<Map<String, Object>> found = new ArrayList<>(NativeQueryRepository.checked("coverage.list", () -> db.iemr(sql, pageParams)));
        boolean more = found.size() > pg.pageSize();
        if (more) found = found.subList(0, pg.pageSize());

        Function<Camp, Integer> key = c -> idAt(c, self.key);
        Map<Integer, List<CampService.CampView>> byId = new java.util.HashMap<>();
        for (CampService.CampView v : views) {
            Integer id = key.apply(v.camp());
            if (id != null) byId.computeIfAbsent(id, x -> new ArrayList<>()).add(v);
        }
        Map<Integer, java.time.LocalDate> lastById = new java.util.HashMap<>();
        for (Camp c : allTime) {
            Integer id = key.apply(c);
            if (id != null) lastById.merge(id, c.getEndDate(), (a, b) -> a.isAfter(b) ? a : b);
        }
        Map<String, Object> carry = com.iemr.tbmja.web.PageSupport.carry(F);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : found) {
            int id = Num.i(r.get(ID_KEYS[depth]));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", r.get(NAME_KEYS[depth]));
            Map<String, Object> query = new LinkedHashMap<>(carry);
            for (int i = 0; i <= depth; i++) {
                if (i < depth) {
                    m.put(ID_KEYS[i], Num.i(r.get(ID_KEYS[i])));
                    m.put(NAME_KEYS[i], r.get(NAME_KEYS[i]));
                }
                query.put(QUERY_KEYS[i], String.valueOf(Num.i(r.get(ID_KEYS[i]))));
            }
            if (!F.team.isEmpty()) query.put("team", F.team);
            m.put("active", activeIds.contains(id));
            m.putAll(campInfo(byId.getOrDefault(id, List.of()), lastById.get(id)));
            m.put("drill", drill(depth == LEVELS.size() - 1 ? "village" : "dashboard", query));
            rows.add(m);
        }
        Map<Integer, Long> screened = screenedByRow(depth, F, rows);
        for (Map<String, Object> m : rows) m.put("screened", screened.getOrDefault((Integer) m.get("id"), 0L));
        String next = null;
        if (more && !rows.isEmpty()) {
            Map<String, Object> last = rows.get(rows.size() - 1);
            Object n = last.get("name");
            next = new Cursor(pg.sort(), n == null ? "" : String.valueOf(n), (Integer) last.get("id")).encode();
        }
        return new PageOf(count, rows, next);
    }

    /** Address-village column, or the Nikshay chain column, that a row's id is matched on. */
    private static final String[] SCREENED_GROUP = {"d.NikshayStateID", "t.NikshayDistrictID", "f.NikshayTUID",
            "v.NikshayFacilityID", "ad.PermVillageId"};

    /**
     * People screened for TB per row of this page, with the formula of indicator 1.0 of "Logic and
     * Formulas.xlsx": a tb_screening row in the period with sympotomatic = 'Yes' OR asymptomatic =
     * 'Yes', counted once per person. The person's place is i_beneficiaryaddress.PermVillageId
     * (Nikshay village id), rolled up the Nikshay chain for PHI / TU / district / state rows. Same
     * dates, camp team and camp-status limits as the dashboard. One grouped query per page.
     */
    Map<Integer, Long> screenedByRow(int depth, Filters F, List<Map<String, Object>> rows) {
        Map<Integer, Long> out = new java.util.HashMap<>();
        if (rows.isEmpty()) return out;
        // the pre-computed table has no camp windows: a camp-status limit reads the per-person facts instead
        // the pre-computed table is per screening day: dateBasis=registration also reads the per-person facts
        Map<Integer, Long> fast = F.campWindows == null && !Reporting.byRegistration(F)
                ? reporting.attempt("coverage.list.screened.agg", () -> screenedByRowAgg(depth, F, rows))
                : reporting.attempt("coverage.list.screened.camp", () -> screenedByRowFacts(depth, F, rows));
        if (fast != null) return fast;
        String I = db.iemrDb();
        String D = db.identityDb();
        Map<String, Object> params = GeoService.filterParams(F);
        List<String> ph = new ArrayList<>();
        int k = 0;
        for (Map<String, Object> r : rows) {
            params.put("rid" + k, r.get("id"));
            ph.add(":rid" + k++);
        }
        String group = SCREENED_GROUP[depth];
        StringBuilder chain = new StringBuilder();
        if (depth < 4) chain.append("\nJOIN ").append(I).append(".m_nikshay_village v ON v.NikshayVillageID = ad.PermVillageId");
        if (depth < 3) chain.append("\nJOIN ").append(I).append(".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID");
        if (depth < 2) chain.append("\nJOIN ").append(I).append(".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID");
        if (depth < 1) chain.append("\nJOIN ").append(I).append(".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID");
        String sql = "SELECT " + group + " rid,\n"
                + "       COUNT(DISTINCT CASE WHEN sr.sympotomatic = 'Yes' OR sr.asymptomatic = 'Yes' THEN sr.ben_reg_id END) screened\n"
                + "FROM " + I + ".tb_screening sr\n"
                + "JOIN " + D + ".i_beneficiarymapping mp ON mp.BenRegId = sr.ben_reg_id AND mp.Deleted = 0\n"
                + "JOIN " + D + ".i_beneficiaryaddress ad ON " + IdentityKeys.address(D, "ad", "mp") + " AND ad.Deleted = 0"
                + chain + "\n"
                + "WHERE (sr.deleted = 0 OR sr.deleted IS NULL)\n"
                + "  AND (ad.PermState IS NULL OR ad.PermState NOT LIKE '%assam%')\n"
                + "  AND " + group + " IN (" + String.join(",", ph) + ")\n"
                + "  " + GeoService.dateSql("sr.visit_date", F) + "\n"
                + "  " + GeoService.teamSql("mp.VanID", F) + "\n"
                + "  " + GeoService.campSql("mp.VanID", "ad.PermVillageId", "mp.CreatedDate", F,
                        GeoService.liveVisitDay(I, "mp.VanID", "ad.PermVillageId", "mp.CreatedDate")) + "\n"
                + "GROUP BY " + group;
        for (Map<String, Object> r : NativeQueryRepository.checked("coverage.list.screened", () -> db.iemr(sql, params))) {
            out.put(Num.i(r.get("rid")), Num.l(r.get("screened")));
        }
        return out;
    }

    /**
     * {@link #screenedByRow} summed from db_reporting.tbmja_agg_screened_village (each person once, on their
     * first symptom-answer day in the period), rolled up the same Nikshay chain from the address village.
     */
    private Map<Integer, Long> screenedByRowAgg(int depth, Filters F, List<Map<String, Object>> rows) {
        String I = db.iemrDb();
        Map<String, Object> params = GeoService.filterParams(F);
        List<String> ph = new ArrayList<>();
        int k = 0;
        for (Map<String, Object> r : rows) {
            params.put("rid" + k, r.get("id"));
            ph.add(":rid" + k++);
        }
        String group = depth == 4 ? "a.village_id" : SCREENED_GROUP[depth];
        StringBuilder chain = new StringBuilder();
        if (depth < 4) chain.append("\nJOIN ").append(I).append(".m_nikshay_village v ON v.NikshayVillageID = a.village_id");
        if (depth < 3) chain.append("\nJOIN ").append(I).append(".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID");
        if (depth < 2) chain.append("\nJOIN ").append(I).append(".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID");
        if (depth < 1) chain.append("\nJOIN ").append(I).append(".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID");
        String sql = "SELECT " + group + " rid, COALESCE(SUM(a.people), 0) screened\n"
                + "FROM " + reporting.table("tbmja_agg_screened_village") + " a"
                + chain + "\n"
                + "WHERE " + com.iemr.tbmja.disease.tb.TbIndicatorService.firstInRange("a", F) + "\n"
                + "  AND " + group + " IN (" + String.join(",", ph) + ")\n"
                + "  " + GeoService.teamSql("a.van_id", F) + "\n"
                + "GROUP BY " + group;
        Map<Integer, Long> out = new java.util.HashMap<>();
        for (Map<String, Object> r : db.iemr(sql, params)) out.put(Num.i(r.get("rid")), Num.l(r.get("screened")));
        return out;
    }

    /** tbmja_fact_ben_map column of each depth: state, district, TU, PHI, village. */
    private static final String[] SCREENED_MAP_COL = {"state_id", "district_id", "tu_id", "facility_id", "village_id"};

    /**
     * {@link #screenedByRow} on db_reporting's per-person facts (screening rows, mapping, address owners), for
     * requests the pre-computed table cannot answer (a camp-status limit). Area and camp windows come from
     * {@link com.iemr.tbmja.reporting.Reporting#mapWhere}, as in the TB indicators.
     */
    private Map<Integer, Long> screenedByRowFacts(int depth, Filters F, List<Map<String, Object>> rows) {
        Map<Integer, Long> area = screenedByRowArea(depth, F, rows);
        if (area != null) return area;
        Map<String, Object> params = new LinkedHashMap<>();
        String where = reporting.mapWhere(F, "m", params) + " " + Reporting.regDate("m", F);
        List<String> ph = new ArrayList<>();
        int k = 0;
        for (Map<String, Object> r : rows) {
            params.put("rid" + k, r.get("id"));
            ph.add(":rid" + k++);
        }
        String group = "m." + SCREENED_MAP_COL[depth];
        String sql = "SELECT " + group + " rid, COUNT(DISTINCT sc.ben_reg_id) screened\n"
                + "FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "JOIN " + reporting.table("tbmja_fact_ben_map") + " m ON m.ben_reg_id = sc.ben_reg_id\n"
                + "WHERE (sc.sym_yes = 1 OR sc.asym_yes = 1)\n"
                + "  AND " + group + " IN (" + String.join(",", ph) + ")\n"
                + "  " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  " + where + "\n"
                + "GROUP BY " + group;
        Map<Integer, Long> out = new java.util.HashMap<>();
        for (Map<String, Object> r : db.iemr(sql, params)) out.put(Num.i(r.get("rid")), Num.l(r.get("screened")));
        return out;
    }

    /**
     * {@link #screenedByRowFacts} summed from the nightly area tables (the breakdown's "screened",
     * TbIndicatorService.AREA_AGG): by registration date the people registered in the period with a symptom answer
     * on any date (tbmja_agg_area_reg), else each person on their first symptom-answer day in the period
     * (tbmja_agg_area_screen, kind 4). Null when those tables cannot answer F (Reporting.areaWhere).
     */
    private Map<Integer, Long> screenedByRowArea(int depth, Filters F, List<Map<String, Object>> rows) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = reporting.areaWhere(F, "a", params);
        if (where == null) return null;
        List<String> ph = new ArrayList<>();
        int k = 0;
        for (Map<String, Object> r : rows) {
            params.put("rid" + k, r.get("id"));
            ph.add(":rid" + k++);
        }
        String group = "a." + SCREENED_MAP_COL[depth];
        String sql = Reporting.byRegistration(F)
                ? "SELECT " + group + " rid, COALESCE(SUM(CASE WHEN a.sym = 1 OR a.asym = 1 THEN a.people END), 0) screened\n"
                        + "FROM " + reporting.table("tbmja_agg_area_reg") + " a\n"
                        + "WHERE 1 = 1 " + GeoService.dateSql("a.reg_day", F)
                : "SELECT " + group + " rid, COALESCE(SUM(a.people), 0) screened\n"
                        + "FROM " + reporting.table("tbmja_agg_area_screen") + " a\n"
                        + "WHERE a.kind = 4 AND " + com.iemr.tbmja.disease.tb.TbIndicatorService.firstInRange("a", F);
        // only areas with someone screened, as the per-person count (people not screened are in tbmja_agg_area_reg)
        sql += "\n  AND " + group + " IN (" + String.join(",", ph) + ")\n  " + where + "\nGROUP BY " + group + "\nHAVING screened > 0";
        Map<Integer, Long> out = new java.util.HashMap<>();
        for (Map<String, Object> r : db.iemr(sql, params)) out.put(Num.i(r.get("rid")), Num.l(r.get("screened")));
        return out;
    }

    /** Pages rows already built in memory (camp teams) with the same sort and cursor rules as SQL. */
    static PageOf pageInMemory(List<Map<String, Object>> all, Paging pg, Cursor after) {
        java.util.Comparator<Map<String, Object>> byId = java.util.Comparator.comparingInt(r -> (Integer) r.get("id"));
        java.util.Comparator<Map<String, Object>> cmp = pg.sort().equals("id") ? byId
                : java.util.Comparator.<Map<String, Object>, String>comparing(r -> nameOf(r)).thenComparing(byId);
        List<Map<String, Object>> sorted = new ArrayList<>(all);
        sorted.sort(cmp);
        int from;
        if (after != null) {
            Map<String, Object> probe = new LinkedHashMap<>();
            probe.put("id", after.id());
            probe.put("name", after.name());
            from = 0;
            while (from < sorted.size() && cmp.compare(sorted.get(from), probe) <= 0) from++;
        } else {
            from = (int) Math.min(sorted.size(), (long) (pg.page() - 1) * pg.pageSize());
        }
        int to = Math.min(sorted.size(), from + pg.pageSize());
        List<Map<String, Object>> rows = new ArrayList<>(sorted.subList(from, to));
        String next = null;
        if (to < sorted.size() && !rows.isEmpty()) {
            Map<String, Object> last = rows.get(rows.size() - 1);
            next = new Cursor(pg.sort(), nameOf(last), (Integer) last.get("id")).encode();
        }
        return new PageOf(sorted.size(), rows, next);
    }

    private static String nameOf(Map<String, Object> r) {
        Object n = r.get("name");
        return n == null ? "" : String.valueOf(n);
    }

    /** Camp team rows (in Java: the team set comes from the visits in i_ben_flow_outreach). Sorted by {@link #pageInMemory}. */
    private List<Map<String, Object>> teamRows(Set<Integer> all, Set<Integer> act, String status, String needle,
                                               List<CampService.CampView> views, List<Camp> allTime, Filters F) {
        List<Integer> ids = new ArrayList<>();
        for (Integer t : all) {
            boolean a = act.contains(t);
            if ("active".equals(status) && !a) continue;
            if ("inactive".equals(status) && a) continue;
            ids.add(t);
        }
        Map<Integer, String> names = teamNames(ids);
        Map<String, Object> carry = com.iemr.tbmja.web.PageSupport.carry(F);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Integer t : ids) {
            String name = names.getOrDefault(t, "Van " + t);
            if (!needle.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT))) continue;
            List<CampService.CampView> mine = new ArrayList<>();
            Set<Integer> villages = new LinkedHashSet<>();
            for (CampService.CampView v : views) {
                if (!t.equals(v.camp().getVanId())) continue;
                mine.add(v);
                if (v.camp().getVillageId() != null) villages.add(v.camp().getVillageId());
            }
            java.time.LocalDate last = allTime.stream().filter(c -> t.equals(c.getVanId())).map(Camp::getEndDate)
                    .max(java.util.Comparator.naturalOrder()).orElse(null);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t);
            m.put("name", name);
            m.put("active", act.contains(t));
            m.putAll(campInfo(mine, last));
            m.put("villagesInPeriod", villages.size());
            Map<String, Object> query = new LinkedHashMap<>(carry);
            String[] picks = {F.state, F.district, F.tu, F.facility, F.village};
            for (int i = 0; i < picks.length; i++) if (!picks[i].isEmpty()) query.put(QUERY_KEYS[i], picks[i]);
            query.put("team", String.valueOf(t));
            m.put("drill", drill("dashboard", query));
            rows.add(m);
        }
        return rows;
    }

    private Map<Integer, String> teamNames(List<Integer> ids) {
        Map<Integer, String> out = new java.util.HashMap<>();
        if (ids.isEmpty()) return out;
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> ph = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            params.put("tm" + i, ids.get(i));
            ph.add(":tm" + i);
        }
        String sql = "SELECT VanID id, IFNULL(NULLIF(TRIM(VanName),''), CONCAT('Van ', VanID)) name FROM "
                + db.iemrDb() + ".m_van WHERE VanID IN (" + String.join(",", ph) + ")";
        for (Map<String, Object> r : NativeQueryRepository.checked("coverage.teamNames", () -> db.iemr(sql, params))) {
            out.put(Num.i(r.get("id")), String.valueOf(r.get("name")));
        }
        return out;
    }

    static Integer idAt(Camp c, String level) {
        return switch (level) {
            case "state" -> c.getStateId();
            case "district" -> c.getDistrictId();
            case "tu" -> c.getTuId();
            case "facility" -> c.getFacilityId();
            case "village" -> c.getVillageId();
            default -> c.getVanId();
        };
    }

    /**
     * The camp shown on a row: in the period, the ongoing camp, else the latest conducted one; with
     * none in the period, NO_CAMP plus the day of the last camp ever held there (lastCampDate), so
     * an inactive village shows how long it has been without a camp.
     */
    static Map<String, Object> campInfo(List<CampService.CampView> inPeriod, java.time.LocalDate lastCampDate) {
        CampService.CampView pick = null;
        for (CampService.CampView v : inPeriod) {
            boolean better = pick == null
                    || (v.status() == com.iemr.tbmja.dto.CampStatus.ONGOING && pick.status() != com.iemr.tbmja.dto.CampStatus.ONGOING)
                    || (v.status() == pick.status() && v.camp().getEndDate().isAfter(pick.camp().getEndDate()));
            if (better) pick = v;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        Camp shown = pick == null ? null : pick.camp();
        m.put("campStatus", pick == null ? "NO_CAMP" : pick.status().name());
        m.put("campStatusLabel", pick == null ? "No camp in period" : pick.status().label);
        m.put("campId", shown == null ? null : shown.getId());
        m.put("campStartDate", shown == null ? null : shown.getStartDate().toString());
        m.put("campEndDate", shown == null ? null : shown.getEndDate().toString());
        m.put("lastCampDate", lastCampDate == null ? null : lastCampDate.toString());
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put("conducted", 0L);
        counts.put("ongoing", 0L);
        long visitDays = 0;
        long people = 0;
        for (CampService.CampView v : inPeriod) {
            counts.merge(v.status() == com.iemr.tbmja.dto.CampStatus.ONGOING ? "ongoing" : "conducted", 1L, Long::sum);
            visitDays += v.camp().getDays();
            people += v.camp().getPeople();
        }
        m.put("campsInPeriod", counts);
        m.put("visitDaysInPeriod", visitDays);
        m.put("peopleInPeriod", people);
        return m;
    }

    /** Where a row click goes: "dashboard" = drill in with {@code query}; "village" = village camp summary. */
    private static Map<String, Object> drill(String opens, Map<String, Object> query) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opens", opens);
        m.put("query", query);
        m.put("href", com.iemr.tbmja.support.Fmt.qs("/", query));
        return m;
    }

    private static Map<String, Object> level(String k, String l, long tot, long act) {
        long a = Math.min(act, tot);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("k", k);
        m.put("l", l);
        m.put("tot", tot);
        m.put("act", a);
        m.put("inactive", tot - a);
        return m;
    }
}
