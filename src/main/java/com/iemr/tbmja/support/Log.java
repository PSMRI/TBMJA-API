package com.iemr.tbmja.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * JSON-line logger. Each record carries the request id, method, path and user from {@link MDC}.
 */
public final class Log {

    private static final Logger OUT = LoggerFactory.getLogger("tbmja");
    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    public static final String REQ = "req";
    public static final String METHOD = "method";
    public static final String PATH = "path";
    public static final String USER = "user";

    private Log() {
    }

    public static void info(String msg) { write("info", msg, Map.of()); }
    public static void info(String msg, Map<String, ?> extra) { write("info", msg, extra); }
    public static void warn(String msg) { write("warn", msg, Map.of()); }
    public static void warn(String msg, Map<String, ?> extra) { write("warn", msg, extra); }
    public static void error(String msg) { write("error", msg, Map.of()); }
    public static void error(String msg, Map<String, ?> extra) { write("error", msg, extra); }

    private static void write(String level, String msg, Map<String, ?> extra) {
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("ts", Instant.now().toString());
        rec.put("level", level);
        rec.put("msg", msg);
        rec.put("req", MDC.get(REQ));
        rec.put("method", MDC.get(METHOD));
        rec.put("path", MDC.get(PATH));
        rec.put("user", MDC.get(USER));
        if (extra != null) rec.putAll(extra);
        rec.values().removeIf(v -> v == null || "".equals(v));
        String line;
        try {
            line = JSON.writeValueAsString(rec);
        } catch (Exception e) {
            line = rec.toString();
        }
        switch (level) {
            case "error" -> OUT.error(line);
            case "warn" -> OUT.warn(line);
            default -> OUT.info(line);
        }
    }

    public static String clip(Object text, int max) {
        String s = text == null ? "" : String.valueOf(text).replaceAll("\\s+", " ").trim();
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    public static String clipSql(String sql) {
        return clip(sql, 400);
    }

    /** Error fields for a log record (code, sqlState, message, short stack). */
    public static Map<String, Object> err(Throwable err) {
        return err(err, Map.of());
    }

    public static Map<String, Object> err(Throwable err, Map<String, ?> extra) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (err != null) {
            SQLException sql = findSql(err);
            if (sql != null) {
                out.put("errno", sql.getErrorCode());
                out.put("sqlState", sql.getSQLState());
                out.put("message", sql.getMessage());
            } else {
                out.put("code", err.getClass().getSimpleName());
                out.put("message", err.getMessage());
            }
            out.put("stack", Arrays.stream(err.getStackTrace()).limit(5)
                    .map(StackTraceElement::toString).collect(Collectors.joining(" | ")));
        }
        if (extra != null) out.putAll(extra);
        out.values().removeIf(v -> v == null || "".equals(v));
        return out;
    }

    public static SQLException findSql(Throwable t) {
        while (t != null) {
            if (t instanceof SQLException s) return s;
            t = t.getCause();
        }
        return null;
    }

    /** Use around a query that returns a safe default so the failure still appears in logs. */
    public static <T> Function<Throwable, T> fallback(String where, T value) {
        return err -> {
            warn("query.fallback", err(err, Map.of("where", where)));
            return value;
        };
    }
}
