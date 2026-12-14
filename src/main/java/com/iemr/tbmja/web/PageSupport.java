package com.iemr.tbmja.web;

import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.Log;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Shared API plumbing: scopedFilters, crumbs, api(). */
@Component
public class PageSupport {

    private final GeoService geo;
    private final MysqlStatus mysql;
    private final CampService camps;

    public PageSupport(GeoService geo, MysqlStatus mysql, CampService camps) {
        this.geo = geo;
        this.mysql = mysql;
        this.camps = camps;
    }

    /**
     * Request filters: geography, dates (default: last 30 days) and the camp status limit, from the request.
     *
     * <p>No per-user geography: by design every signed-in user may see every area (the same rule as the
     * beneficiary profile and X-ray routes). The role fields of {@link Filters} ({@code denyGeo},
     * {@code scopeStates}, {@code scopeTeams}) are left unset, which the query builders read as "no limit".</p>
     */
    public Filters scopedFilters(HttpServletRequest req) {
        Filters F = geoScopedFilters(req);
        return camps == null || !mysql.isOk() ? F : camps.applyCampFilters(F);
    }

    private static Filters geoScopedFilters(HttpServletRequest req) {
        return Filters.parse(req.getParameterMap());
    }

    /** Drill-down levels in order, with the label used when a name is missing. */
    private static final String[][] LEVELS = {
            {"state", "State"}, {"district", "District"}, {"tu", "TB unit"},
            {"facility", "PHI"}, {"village", "Village"}, {"team", "Camp team"},
    };

    /** Breadcrumb with every level clickable (no user scope); used by tests and old callers. */
    public static List<Map<String, Object>> crumbs(Filters F, String base, Map<String, String> names) {
        return crumbs(F, base, names, null, "National");
    }

    /**
     * Breadcrumb of the current drill-down path: top, state, district, TU, PHI, village, camp team.
     *
     * <p>Each crumb carries {@code query}: the request params that open that level (geography up to
     * it, plus the same dates / camp status), and {@code href}, the page link with them. A
     * crumb is {@code clickable} when it is not the current level and the user may view it: the
     * level below it is not locked to the user's area (a District Admin cannot open the state or
     * National view, so those crumbs are shown but not clickable).</p>
     *
     * @param locked levels that are not clickable; null = nothing locked
     */
    public static List<Map<String, Object>> crumbs(Filters F, String base, Map<String, String> names,
                                                   Map<String, Boolean> locked, String topLabel) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("state", F.state);
        values.put("district", F.district);
        values.put("tu", F.tu);
        values.put("facility", F.facility);
        values.put("village", F.village);
        values.put("team", F.team);

        List<Map<String, Object>> parts = new ArrayList<>();
        Map<String, Object> query = carry(F);
        parts.add(crumb("national", null, topLabel, base, query, !isLocked(locked, "state")));
        boolean geoDone = false;
        for (int i = 0; i < LEVELS.length; i++) {
            String level = LEVELS[i][0];
            String id = values.get(level);
            boolean team = level.equals("team");
            if (!team && (geoDone || id.isEmpty())) {
                geoDone = true;
                continue;
            }
            if (id.isEmpty()) continue;
            query = new LinkedHashMap<>(query);
            query.put(level, id);
            String next = i + 1 < LEVELS.length ? LEVELS[i + 1][0] : null;
            String label = or(names == null ? null : names.get(level), LEVELS[i][1]);
            parts.add(crumb(level, id, label, base, query, next == null || !isLocked(locked, next)));
        }
        Map<String, Object> last = parts.get(parts.size() - 1);
        last.put("current", true);
        last.put("clickable", false);
        return parts;
    }

    /** Non-geography params kept when moving up: explicit dates (or dates=all), and camp status. */
    public static Map<String, Object> carry(Filters F) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (!F.defaultDates && (!F.from.isEmpty() || !F.to.isEmpty())) {
            m.put("from", F.from);
            m.put("to", F.to);
        } else if (!F.dates.isEmpty()) {
            m.put("dates", F.dates);
        }
        if (!F.campStatus.isEmpty()) m.put("campStatus", F.campStatus);
        if (!F.dateBasis.isEmpty()) m.put("dateBasis", F.dateBasis);
        return m;
    }

    private static boolean isLocked(Map<String, Boolean> locked, String level) {
        return locked != null && Boolean.TRUE.equals(locked.get(level));
    }

    private static String or(String v, String d) {
        return v == null || v.isEmpty() ? d : v;
    }

    private static Map<String, Object> crumb(String level, String id, String label, String base,
                                             Map<String, Object> query, boolean clickable) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("level", level);
        m.put("id", id);
        m.put("label", label);
        m.put("current", false);
        m.put("clickable", clickable);
        m.put("query", query);
        m.put("href", Fmt.qs(base, query));
        return m;
    }

    /** JSON error carrying an HTTP status (err.status in app.js). */
    public static class ApiError extends RuntimeException {
        public final int status;

        public ApiError(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }

    /** api(handler) from app.js: 503 when MySQL is down, JSON errors with the request id. */
    public ResponseEntity<Object> api(HttpServletRequest req, Supplier<Object> handler) {
        if (!mysql.isOk()) {
            Log.warn("api.mysql_down", Map.of("status", 503));
            return ResponseEntity.status(503).body(mysqlDown(req));
        }
        try {
            Object result = handler.get();
            // File downloads (Export) build their own response with headers.
            if (result instanceof ResponseEntity<?> file) {
                @SuppressWarnings("unchecked")
                ResponseEntity<Object> same = (ResponseEntity<Object>) file;
                return same;
            }
            return ResponseEntity.ok(result);
        } catch (RuntimeException err) {
            boolean conn = MysqlStatus.isConnError(err);
            int status = err instanceof ApiError a ? a.status
                    : err instanceof ResponseStatusException r ? r.getStatusCode().value()
                    : conn ? 503 : 500;
            Log.error("api.fail", Log.err(err, Map.of("status", status)));
            if (conn) return ResponseEntity.status(503).body(mysqlDown(req));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("error", err instanceof ApiError a && a.status < 500 && a.getMessage() != null ? a.getMessage()
                    : status == 404 ? "not-found" : "query-failed");
            body.put("req", RequestIdFilter.id(req));
            return ResponseEntity.status(HttpStatus.valueOf(status)).body(body);
        }
    }

    public Map<String, Object> mysqlDown(HttpServletRequest req) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "mysql-disconnected");
        body.put("req", RequestIdFilter.id(req));
        body.putAll(mysql.snapshot());
        return body;
    }
}
