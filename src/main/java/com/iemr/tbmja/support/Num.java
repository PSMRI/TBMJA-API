package com.iemr.tbmja.support;

import java.math.BigDecimal;

/** JS-style number coercion: {@code Number(x || 0)}. Never throws; NaN/blank become 0. */
public final class Num {

    private Num() {
    }

    public static double d(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) {
            double x = n.doubleValue();
            return Double.isFinite(x) ? x : 0;
        }
        if (v instanceof Boolean b) return b ? 1 : 0;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return 0;
        try {
            double x = new BigDecimal(s).doubleValue();
            return Double.isFinite(x) ? x : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static long l(Object v) {
        if (v instanceof Long x) return x;
        if (v instanceof Integer x) return x;
        return (long) d(v);
    }

    public static int i(Object v) {
        return (int) l(v);
    }

    /** Positive integer id or null (geo.js num()). */
    public static Long posId(Object v) {
        double x = d(v);
        return x > 0 ? (long) x : null;
    }

    /** True when JS would treat the value as truthy. */
    public static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        if (v instanceof String s) return !s.isEmpty();
        return true;
    }
}
