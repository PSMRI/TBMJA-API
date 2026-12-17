package com.iemr.tbmja.testsupport;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import javax.sql.DataSource;

/**
 * A JDBC DataSource made of proxies: records every statement (and the parameters of prepared ones), answers
 * queries with {@link #rows} and fails the statements {@link #failOn} matches with an SQLException.
 */
public final class JdbcFake {

    /** One statement run, with its prepared-statement parameters in order. */
    public record Ran(String sql, List<Object> params) { }

    public final List<Ran> ran = new java.util.concurrent.CopyOnWriteArrayList<>();
    public Function<String, List<Object[]>> rows = sql -> List.<Object[]>of(new Object[] {1});
    public Predicate<String> failOn = sql -> false;
    /** The vendor error code of the SQLException {@link #failOn} raises (MySQL's, e.g. 1205 lock wait timeout). */
    public int failCode = 0;
    public boolean connectionFails = false;
    /** Typed mode: every row read by column answers a plausible value of the type asked for (row mappers). */
    public boolean typed = false;
    /** Typed mode: text answered for these column labels instead of the default (enum columns). */
    public java.util.Map<String, String> typedStrings = new java.util.HashMap<>();
    /** Column labels the result sets report (c1, c2, .. beyond the list). */
    public List<String> columnNames = new ArrayList<>();

    public DataSource dataSource() {
        return proxy(DataSource.class, (p, m, a) -> {
            if (m.getName().equals("getConnection")) {
                if (connectionFails) throw new SQLException("Communications link failure");
                return connection();
            }
            return defaults(m.getReturnType());
        });
    }

    public Connection connection() {
        return proxy(Connection.class, (p, m, a) -> switch (m.getName()) {
            case "prepareStatement" -> statement(PreparedStatement.class, (String) a[0]);
            case "createStatement" -> statement(Statement.class, null);
            case "getTransactionIsolation" -> Connection.TRANSACTION_REPEATABLE_READ;
            case "isValid" -> true;
            default -> defaults(m.getReturnType());
        });
    }

    private <T extends Statement> T statement(Class<T> type, String prepared) {
        List<Object> params = new ArrayList<>();
        String[] last = {prepared};
        return proxy(type, (p, m, a) -> {
            String name = m.getName();
            if (name.startsWith("set") && a != null && a.length == 2 && a[0] instanceof Integer) {
                params.add(a[1]);
                return null;
            }
            switch (name) {
                case "executeQuery" -> {
                    String sql = a != null && a.length > 0 ? (String) a[0] : prepared;
                    last[0] = sql;
                    record(sql, params);
                    return resultSet(rows.apply(sql));
                }
                case "execute", "executeUpdate", "executeLargeUpdate" -> {
                    String sql = a != null && a.length > 0 && a[0] instanceof String s ? s : prepared;
                    last[0] = sql;
                    record(sql, params);
                    if (m.getReturnType() == boolean.class) return Boolean.FALSE;
                    if (m.getReturnType() == long.class) return Long.valueOf(1L);
                    return Integer.valueOf(1);
                }
                case "getUpdateCount" -> {
                    return 3;
                }
                case "getGeneratedKeys" -> {
                    return resultSet(List.<Object[]>of(new Object[] {16L}));
                }
                default -> {
                    return defaults(m.getReturnType());
                }
            }
        });
    }

    private void record(String sql, List<Object> params) throws SQLException {
        ran.add(new Ran(sql, new ArrayList<>(params)));
        if (failOn.test(sql)) throw new SQLException("boom on " + sql.substring(0, Math.min(40, sql.length())), "HY000", failCode);
    }

    private ResultSet resultSet(List<Object[]> data) {
        int[] at = {-1};
        return proxy(ResultSet.class, (p, m, a) -> {
            switch (m.getName()) {
                case "next" -> {
                    at[0]++;
                    return at[0] < data.size();
                }
                case "getString", "getObject", "getLong", "getInt", "getBoolean", "getShort", "getDouble", "getFloat",
                        "getBigDecimal", "getTimestamp", "getDate", "getTime", "getBytes" -> {
                    if (typed && m.getReturnType() == String.class && a != null && a[0] instanceof String label
                            && typedStrings.containsKey(label)) {
                        return typedStrings.get(label);
                    }
                    if (typed) return typedValue(m.getName(), m.getReturnType(), a);
                    Object v = col(data.get(at[0]), a[0]);
                    return switch (m.getName()) {
                        case "getString" -> v == null ? null : String.valueOf(v);
                        case "getLong" -> v == null ? 0L : Long.parseLong(String.valueOf(v));
                        case "getInt" -> v == null ? 0 : Integer.parseInt(String.valueOf(v));
                        case "getBoolean" -> v != null && !"0".equals(String.valueOf(v));
                        default -> v;
                    };
                }
                case "wasNull" -> {
                    return false;
                }
                case "getMetaData" -> {
                    int n = data.isEmpty() ? 1 : data.get(0).length;
                    return proxy(java.sql.ResultSetMetaData.class, (p2, m2, a2) -> switch (m2.getName()) {
                        case "getColumnCount" -> n;
                        case "getColumnLabel", "getColumnName" -> columnNames.size() >= (Integer) a2[0]
                                ? columnNames.get((Integer) a2[0] - 1) : "c" + a2[0];
                        default -> defaults(m2.getReturnType());
                    });
                }
                default -> {
                    return defaults(m.getReturnType());
                }
            }
        });
    }

    private static Object typedValue(String method, Class<?> ret, Object[] a) {
        Class<?> want = a != null && a.length > 1 && a[1] instanceof Class<?> c ? c : ret;
        if (want == String.class) return "Abnormal";
        if (want == long.class || want == Long.class) return 1L;
        if (want == int.class || want == Integer.class) return 1;
        if (want == short.class || want == Short.class) return (short) 1;
        if (want == double.class || want == Double.class) return 1.5d;
        if (want == float.class || want == Float.class) return 1.5f;
        if (want == boolean.class || want == Boolean.class) return true;
        if (want == java.math.BigDecimal.class) return java.math.BigDecimal.ONE;
        if (want == java.sql.Timestamp.class) return java.sql.Timestamp.valueOf("2026-10-01 10:00:00");
        if (want == java.sql.Date.class) return java.sql.Date.valueOf("2026-10-01");
        if (want == java.sql.Time.class) return java.sql.Time.valueOf("10:00:00");
        if (want == java.time.LocalDate.class) return java.time.LocalDate.of(2026, 10, 1);
        if (want == java.time.LocalDateTime.class) return java.time.LocalDateTime.of(2026, 10, 1, 10, 0);
        if (want == byte[].class) return new byte[] {1};
        return 1L;
    }

    private static Object col(Object[] row, Object index) {
        int i = index instanceof Integer n ? n - 1 : 0;
        return i < row.length ? row[i] : null;
    }

    public boolean ran(String fragment) {
        return ran.stream().anyMatch(r -> r.sql() != null && r.sql().contains(fragment));
    }

    public List<Ran> matching(String fragment) {
        return ran.stream().filter(r -> r.sql() != null && r.sql().contains(fragment)).toList();
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler h) {
        return (T) Proxy.newProxyInstance(JdbcFake.class.getClassLoader(), new Class<?>[] {type}, h);
    }

    private static Object defaults(Class<?> t) {
        if (t == boolean.class) return false;
        if (t == int.class) return 0;
        if (t == long.class) return 0L;
        if (t == double.class) return 0d;
        if (t == float.class) return 0f;
        if (t == short.class) return (short) 0;
        if (t == byte.class) return (byte) 0;
        return null;
    }
}
