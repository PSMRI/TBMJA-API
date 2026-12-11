package com.iemr.tbmja.repository;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.support.Log;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thin query layer over the application's MySQL pool ({@code spring.datasource}, Spring Boot's own
 * datasource, as the clinical assessment module uses it). SQL uses {@code :name} placeholders and
 * fully-qualified schema names, so one connection reads db_iemr, db_identity and db_reporting.
 * Every call retries once after a connection error.
 */
@Component
public class NativeQueryRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final MysqlStatus status;
    private final AppProperties props;
    private final boolean readsReporting;

    @Autowired
    public NativeQueryRepository(DataSource dataSource, MysqlStatus status, AppProperties props) {
        this(dataSource, status, props, true);
    }

    /** Tests pass false to see the queries as written. */
    NativeQueryRepository(DataSource dataSource, MysqlStatus status, AppProperties props, boolean readsReporting) {
        this.jdbc = template(dataSource, props);
        this.status = status;
        this.props = props;
        this.readsReporting = readsReporting;
    }

    private static NamedParameterJdbcTemplate template(DataSource ds, AppProperties props) {
        JdbcTemplate t = new JdbcTemplate(ds);
        t.setQueryTimeout(props.getMysql().getQueryTimeoutSeconds());
        return new NamedParameterJdbcTemplate(t);
    }

    /** Schema names. */
    public String iemrDb() { return props.getMysql().getIemr(); }
    public String identityDb() { return props.getMysql().getIdentity(); }

    public List<Map<String, Object>> iemr(String sql) { return query(sql, Map.of()); }
    public List<Map<String, Object>> iemr(String sql, Map<String, ?> params) { return query(sql, params); }
    public List<Map<String, Object>> identity(String sql) { return identity(sql, Map.of()); }
    public List<Map<String, Object>> identity(String sql, Map<String, ?> params) { return query(sql, params); }
    public List<Map<String, Object>> dashboard(String sql) { return query(sql, Map.of()); }
    public List<Map<String, Object>> dashboard(String sql, Map<String, ?> params) { return query(sql, params); }

    public List<Map<String, Object>> query(String sql, Map<String, ?> params) {
        String q = toReporting(sql);
        return withRetry(q, () -> jdbc.queryForList(q, source(params)));
    }

    /**
     * A query on the source databases as written, never pointed at db_reporting: for the nightly job's own
     * look-ups (which tables to copy from), never for an API answer.
     */
    public List<Map<String, Object>> sourceQuery(String sql, Map<String, ?> params) {
        return withRetry(sql, () -> jdbc.queryForList(sql, source(params)));
    }

    private volatile Pattern sourceRef;

    /** True: the APIs read only db_reporting (false only in tests). */
    public boolean readsReporting() {
        return readsReporting;
    }

    /**
     * With db_reporting on, points every {@code db_iemr.<table>} / {@code db_identity.<table>} of a query at its
     * nightly copy {@code db_reporting.tbmja_src_<table>}, so an API never reads the source databases. A table
     * that is not copied fails the query (add it to ReportingEtlSql.MIRRORS). Off: the query is unchanged.
     */
    public String toReporting(String sql) {
        if (!readsReporting() || sql == null) return sql;
        Pattern p = sourceRef;
        if (p == null) {
            p = Pattern.compile("`?(" + Pattern.quote(iemrDb()) + "|" + Pattern.quote(identityDb()) + ")`?\\.`?(\\w+)`?");
            sourceRef = p;
        }
        Matcher m = p.matcher(sql);
        if (!m.find()) return sql;
        Set<String> iemr = com.iemr.tbmja.reporting.Reporting.mirrored(false);
        Set<String> identity = com.iemr.tbmja.reporting.Reporting.mirrored(true);
        StringBuilder out = new StringBuilder();
        do {
            boolean isIdentity = m.group(1).equals(identityDb()) && !m.group(1).equals(iemrDb());
            String table = m.group(2);
            if (!(isIdentity ? identity : iemr).contains(table)) {
                throw new IllegalStateException("not copied to " + props.getReporting().getSchema() + ": " + m.group(1) + "." + table);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(props.getReporting().getSchema() + ".tbmja_src_" + table));
        } while (m.find());
        m.appendTail(out);
        return out.toString();
    }

    /** First row or an empty map (never null). */
    public Map<String, Object> first(String sql, Map<String, ?> params) {
        List<Map<String, Object>> rows = query(sql, params);
        return rows.isEmpty() ? new LinkedHashMap<>() : rows.get(0);
    }

    /** INSERT / UPDATE / DELETE / DDL. Returns affected rows. */
    public int exec(String sql) { return exec(sql, Map.of()); }

    public int exec(String sql, Map<String, ?> params) {
        return withRetry(sql, () -> jdbc.update(sql, source(params)));
    }

    /** INSERT returning the generated id. */
    public long insert(String sql, Map<String, ?> params) {
        return withRetry(sql, () -> {
            KeyHolder kh = new GeneratedKeyHolder();
            jdbc.update(sql, source(params), kh);
            Number key = kh.getKey();
            return key == null ? 0L : key.longValue();
        });
    }

    /**
     * Runs a query that the response depends on. A failure is logged with {@code where} and
     * rethrown, so the API answers 503 (MySQL down) or 500 {"error":"query-failed"} instead of
     * silently returning zeros.
     */
    public static <T> T checked(String where, Supplier<T> fn) {
        try {
            return fn.get();
        } catch (RuntimeException err) {
            throw failed(where, err);
        }
    }

    /**
     * Runs a query whose result is a nice-to-have (one section of the beneficiary card, a display
     * name). On failure logs query.fallback and returns {@code fallback}. Never use it for counts.
     */
    public static <T> T optional(String where, Supplier<T> fn, T fallback) {
        try {
            return fn.get();
        } catch (RuntimeException err) {
            return Log.<T>fallback(where, fallback).apply(err);
        }
    }

    /** Logs a failed query with where it happened and returns the error to rethrow. */
    public static RuntimeException failed(String where, RuntimeException err) {
        Log.warn("query.failed", Log.err(err, Map.of("where", where)));
        return err;
    }

    private static MapSqlParameterSource source(Map<String, ?> params) {
        MapSqlParameterSource src = new MapSqlParameterSource();
        if (params != null) params.forEach(src::addValue);
        return src;
    }

    private <T> T withRetry(String sql, Supplier<T> fn) {
        RuntimeException last = null;
        long started = System.currentTimeMillis();
        for (int i = 0; i < 2; i++) {
            try {
                T out = fn.get();
                if (!status.isOk()) status.markUp();
                return out;
            } catch (RuntimeException err) {
                last = err;
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("attempt", i + 1);
                extra.put("ms", System.currentTimeMillis() - started);
                extra.put("sql", Log.clipSql(sql));
                Log.error("mysql.query", Log.err(err, extra));
                boolean conn = MysqlStatus.isConnError(err);
                if (conn) status.markDown(err);
                if (!conn || i == 1) throw err;
                status.resetPool();
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw err;
                }
            }
        }
        throw last;
    }
}
