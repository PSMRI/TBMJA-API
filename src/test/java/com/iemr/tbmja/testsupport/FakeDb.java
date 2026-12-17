package com.iemr.tbmja.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.service.ProgramGeography;
import com.iemr.tbmja.support.DashCache;

/**
 * A NativeQueryRepository mock for service tests: records every SQL and its params, and answers each query with
 * the rows {@link #rows} gives for it (by default one {@link AnyRow}, whose unknown columns read as plausible
 * values). Also builds the real Reporting, GeoService and DashCache (Redis unavailable: computed every time)
 * on top of it.
 */
public final class FakeDb {

    /** One recorded query. */
    public record Call(String sql, Map<String, ?> params) { }

    public final List<Call> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    public final NativeQueryRepository db = mock(NativeQueryRepository.class);
    /** Rows returned for a SQL; replace to steer a test. */
    public Function<String, List<Map<String, Object>>> rows = sql -> List.of(AnyRow.forSql(sql));
    /** db_reporting's last successful run; null = reporting never ran. */
    public String reportingAsOf = "2026-12-10 02:00:00";
    /** The nightly area tables (Reporting.areaWhere) are built; null = answer their check from {@link #rows}. */
    public Boolean areaTablesBuilt = true;
    /** Whether the last successful run published the other nightly tables asked about (null: ask rows). */
    public Boolean tablesPublished = true;

    public FakeDb() {
        when(db.iemr(anyString())).thenAnswer(inv -> answer(inv.getArgument(0), Map.of()));
        when(db.iemr(anyString(), anyMap())).thenAnswer(inv -> answer(inv.getArgument(0), inv.getArgument(1)));
        when(db.identity(anyString())).thenAnswer(inv -> answer(inv.getArgument(0), Map.of()));
        when(db.identity(anyString(), anyMap())).thenAnswer(inv -> answer(inv.getArgument(0), inv.getArgument(1)));
        when(db.dashboard(anyString())).thenAnswer(inv -> answer(inv.getArgument(0), Map.of()));
        when(db.dashboard(anyString(), anyMap())).thenAnswer(inv -> answer(inv.getArgument(0), inv.getArgument(1)));
        when(db.query(anyString(), anyMap())).thenAnswer(inv -> answer(inv.getArgument(0), inv.getArgument(1)));
        when(db.sourceQuery(anyString(), anyMap())).thenAnswer(inv -> answer(inv.getArgument(0), inv.getArgument(1)));
        when(db.first(anyString(), anyMap())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("tbmja_etl_run_log") && sql.contains("MAX(started_at)") && !sql.contains("tables_published")) {
                calls.add(new Call(sql, inv.getArgument(1)));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("asOf", reportingAsOf);
                return m;
            }
            if (sql.contains("tables_published")) {
                Map<String, ?> params = inv.getArgument(1);
                // Reporting.areaTables asks for all of ReportingProfileSql.AREA_TABLES, tbmja_agg_area_screen among them
                boolean area = params.values().stream().anyMatch(v -> String.valueOf(v).contains("\"tbmja_agg_area_screen\""));
                Boolean flag = area ? areaTablesBuilt : tablesPublished;
                if (flag != null) {
                    calls.add(new Call(sql, params));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tables_published", flag ? 1L : 0L);
                    return m;
                }
            }
            List<Map<String, Object>> r = answer(sql, inv.getArgument(1));
            return r.isEmpty() ? new LinkedHashMap<>() : r.get(0);
        });
        when(db.exec(anyString())).thenAnswer(inv -> { calls.add(new Call(inv.getArgument(0), Map.of())); return 1; });
        when(db.exec(anyString(), anyMap())).thenAnswer(inv -> { calls.add(new Call(inv.getArgument(0), inv.getArgument(1))); return 1; });
        when(db.insert(anyString(), anyMap())).thenAnswer(inv -> { calls.add(new Call(inv.getArgument(0), inv.getArgument(1))); return 7L; });
        when(db.iemrDb()).thenReturn("db_iemr");
        when(db.identityDb()).thenReturn("db_identity");
        when(db.readsReporting()).thenReturn(false);
        when(db.toReporting(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private List<Map<String, Object>> answer(String sql, Map<String, ?> params) {
        calls.add(new Call(sql, params));
        return rows.apply(sql);
    }

    public Reporting reporting() {
        return new Reporting(db, new AppProperties());
    }

    public GeoService geo() {
        GeoService g = new GeoService(db, ProgramGeography.all());
        g.setReporting(reporting());
        return g;
    }

    public static ProgramGeography stopTb() {
        return new ProgramGeography(new DefaultResourceLoader(), "classpath:geography/stoptb_program_geography.csv");
    }

    /** The real cache with Redis down: every call computes. */
    public static DashCache cache() {
        return new DashCache(mock(StringRedisTemplate.class), new ObjectMapper().findAndRegisterModules(), new AppProperties());
    }

    /** All SQL run so far, joined, for contains-checks. */
    public String allSql() {
        StringBuilder b = new StringBuilder();
        for (Call c : calls) b.append(c.sql()).append('\n');
        return b.toString();
    }

    public boolean ran(String fragment) {
        return calls.stream().anyMatch(c -> c.sql().contains(fragment));
    }

    /**
     * A result row whose columns not set explicitly read as plausible values from their name: dates for *date/*At,
     * text for names/labels, ids for *id, else a small count.
     */
    public static final class AnyRow extends LinkedHashMap<String, Object> {
        public AnyRow(Object... kv) {
            for (int i = 0; i + 1 < kv.length; i += 2) put(String.valueOf(kv[i]), kv[i + 1]);
        }

        @Override
        public Object get(Object key) {
            if (super.containsKey(key)) return super.get(key);
            return guess(String.valueOf(key));
        }

        @Override
        public Object getOrDefault(Object key, Object def) {
            return get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return true;
        }

        private static final java.util.regex.Pattern ALIAS =
                java.util.regex.Pattern.compile("(?i)\\b([a-z_][a-z0-9_]*)\\s*(?=,|\\s+FROM\\b|\\s*$)");

        /**
         * A row holding a value for every name that ends a select item in {@code sql} (its column aliases), so the
         * values survive a JSON round trip (DashCache), where only real entries are kept.
         */
        public static AnyRow forSql(String sql) {
            AnyRow r = new AnyRow();
            java.util.regex.Matcher m = ALIAS.matcher(sql == null ? "" : sql);
            while (m.find()) {
                String k = m.group(1);
                if (!k.equalsIgnoreCase("NULL") && !k.equalsIgnoreCase("END")) r.put(k, guess(k));
            }
            return r;
        }

        static Object guess(String k) {
            String l = k.toLowerCase();
            if (l.endsWith("json")) return null;
            if (l.contains("month") || l.equals("ym")) return "2026-11";
            if (l.contains("date") || l.endsWith("at") || l.equals("day") || l.endsWith("day") || l.contains("week")
                    || l.equals("dob") || l.contains("from") || l.endsWith("to") || l.contains("start") || l.contains("end")) {
                return "2026-11-02";
            }
            if (l.endsWith("id") || l.endsWith("ids") || l.contains("regid") || l.equals("ben")) return 105100000000031582L;
            if (l.contains("name") || l.contains("label") || l.contains("status") || l.contains("gender") || l.contains("sex")
                    || l.contains("result") || l.contains("type") || l.contains("text") || l.contains("code")
                    || l.contains("url") || l.contains("title") || l.contains("reason") || l.contains("level")) {
                return "Positive";
            }
            return 3L;
        }
    }
}
