package com.iemr.tbmja.support;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Formatting helpers shared by services and templates (utils.js). */
public final class Fmt {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter FD = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter FDS = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private Fmt() {
    }

    public static boolean isBlank(Object v) {
        if (v == null) return true;
        if (v instanceof Double d && !Double.isFinite(d)) return true;
        if (v instanceof Float f && !Float.isFinite(f)) return true;
        if (v instanceof String s) {
            String t = s.trim();
            return t.isEmpty() || t.equals("null") || t.equals("undefined") || t.equals("NaN") || t.equals("—");
        }
        return false;
    }

    public static String textOr(Object v, String empty) {
        if (isBlank(v)) return empty;
        return String.valueOf(v).trim();
    }

    public static String textOr(Object v) {
        return textOr(v, "Not recorded");
    }

    public static double numOr(Object v, double fallback) {
        if (isBlank(v) && !(v instanceof Number n && n.doubleValue() == 0)) return fallback;
        if (v instanceof Number n) return Double.isFinite(n.doubleValue()) ? n.doubleValue() : fallback;
        try {
            double x = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(x) ? x : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** numOr(v) as a whole number when it is one (keeps JSON output like JS). */
    public static Number numOr(Object v) {
        return jsNumber(numOr(v, 0));
    }

    public static Number jsNumber(double x) {
        if (x == Math.rint(x) && Math.abs(x) < 9e15) return (long) x;
        return x;
    }

    /** Intl.NumberFormat('en-IN'): 12,34,567.891 */
    public static String fmt(Object n) {
        if (n == null) return "—";
        double x;
        if (n instanceof Number num) x = num.doubleValue();
        else {
            try {
                String s = String.valueOf(n).trim();
                x = s.isEmpty() ? 0 : Double.parseDouble(s);
            } catch (NumberFormatException e) {
                return "—";
            }
        }
        if (Double.isNaN(x)) return "—";
        boolean neg = x < 0;
        x = Math.abs(x);
        double rounded = Math.round(x * 1000d) / 1000d;
        long whole = (long) Math.floor(rounded);
        String frac = String.format(Locale.ROOT, "%.3f", rounded - whole).substring(1).replaceAll("0+$", "");
        if (frac.equals(".")) frac = "";
        String digits = Long.toString(whole);
        StringBuilder sb = new StringBuilder();
        if (digits.length() <= 3) {
            sb.append(digits);
        } else {
            String last3 = digits.substring(digits.length() - 3);
            String rest = digits.substring(0, digits.length() - 3);
            StringBuilder head = new StringBuilder();
            while (rest.length() > 2) {
                head.insert(0, "," + rest.substring(rest.length() - 2));
                rest = rest.substring(0, rest.length() - 2);
            }
            head.insert(0, rest);
            sb.append(head).append(',').append(last3);
        }
        return (neg ? "-" : "") + sb + frac;
    }

    public static ZonedDateTime toDate(Object value) {
        if (value == null) return null;
        try {
            if (value instanceof ZonedDateTime z) return z.withZoneSameInstant(IST);
            if (value instanceof OffsetDateTime o) return o.atZoneSameInstant(IST);
            if (value instanceof Timestamp ts) return ts.toInstant().atZone(IST);
            if (value instanceof java.sql.Date d) return d.toLocalDate().atStartOfDay(IST);
            if (value instanceof Date d) return d.toInstant().atZone(IST);
            if (value instanceof LocalDateTime l) return l.atZone(IST);
            if (value instanceof LocalDate l) return l.atStartOfDay(IST);
            if (value instanceof Instant i) return i.atZone(IST);
            String s = String.valueOf(value).trim();
            if (s.isEmpty()) return null;
            if (s.length() == 10) return LocalDate.parse(s).atStartOfDay(IST);
            if (s.endsWith("Z") || s.matches(".*[+-]\\d\\d:\\d\\d$")) return OffsetDateTime.parse(s).atZoneSameInstant(IST);
            return LocalDateTime.parse(s.replace(' ', 'T')).atZone(IST);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String fd(Object value) {
        if (!Num.truthy(value)) return "—";
        ZonedDateTime d = toDate(value);
        return d == null ? "—" : d.format(FD);
    }

    public static String fds(Object value) {
        if (!Num.truthy(value)) return "—";
        ZonedDateTime d = toDate(value);
        return d == null ? "—" : d.format(FDS);
    }

    /** yyyy-MM-dd or "" (screening.js asDay). */
    public static String asDay(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDate l) return l.toString();
        if (v instanceof java.sql.Date d) return d.toLocalDate().toString();
        if (v instanceof Date || v instanceof LocalDateTime || v instanceof Instant) {
            ZonedDateTime z = toDate(v);
            return z == null ? "" : z.toLocalDate().toString();
        }
        String s = String.valueOf(v);
        return s.length() > 10 ? s.substring(0, 10) : s;
    }

    public static String later() {
        return "<span class=\"later\">Not available</span>";
    }

    public static String laterText() {
        return "Not available";
    }

    public static String esc(Object s) {
        return String.valueOf(s == null ? "" : s)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    public static String qs(String base, Map<String, ?> params) {
        StringBuilder sb = new StringBuilder();
        if (params != null) {
            for (Map.Entry<String, ?> e : params.entrySet()) {
                Object v = e.getValue();
                if (v == null || "".equals(String.valueOf(v))) continue;
                if (sb.length() > 0) sb.append('&');
                sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(String.valueOf(v), StandardCharsets.UTF_8));
            }
        }
        return sb.length() > 0 ? base + "?" + sb : base;
    }

    public static String maskName(Object name) {
        if (!Num.truthy(name)) return "—";
        StringBuilder out = new StringBuilder();
        for (String p : String.valueOf(name).trim().split("\\s+")) {
            if (p.isEmpty()) continue;
            int len = p.codePointCount(0, p.length());
            int keep = len <= 2 ? 1 : len <= 4 ? 2 : 3;
            int cut = p.offsetByCodePoints(0, Math.min(keep, len));
            if (out.length() > 0) out.append(' ');
            out.append(p, 0, cut).append("•".repeat(Math.max(2, len - keep)));
        }
        return out.length() > 0 ? out.toString() : "—";
    }

    public static String maskMob(Object m) {
        String s = m == null ? "" : String.valueOf(m);
        if (s.length() < 8) return laterText();
        return s.substring(0, 2) + "XXXXX" + s.substring(s.length() - 3);
    }

    /** Number as JS would print it inside a template string. */
    public static String js(double x) {
        if (x == Math.rint(x) && Math.abs(x) < 1e15) return Long.toString((long) x);
        return Double.toString(x);
    }

    public static String weeklySvg(List<Map<String, Object>> weeks) {
        if (weeks == null || weeks.isEmpty()) return "";
        double max = 10;
        for (Map<String, Object> w : weeks) max = Math.max(max, Num.d(w.get("main")));
        final double W = 960, H = 220, L = 52, B = 32, T = 14;
        double bw = (W - L - 12) / weeks.size();
        final double mx = max;
        java.util.function.DoubleUnaryOperator y = v -> T + (H - T - B) * (1 - v / mx);
        String font = "font-family=\"Poppins, system-ui, sans-serif\" font-size=\"11\" fill=\"var(--muted)\"";
        StringBuilder g = new StringBuilder();
        int step = max > 4000 ? 2000 : max > 200 ? 50 : 10;
        for (int t = 0; t <= max; t += step) {
            g.append("<line x1=\"").append(js(L)).append("\" x2=\"").append(js(W - 4)).append("\" y1=\"").append(js(y.applyAsDouble(t)))
                    .append("\" y2=\"").append(js(y.applyAsDouble(t))).append("\" stroke=\"var(--line-2)\"/>");
            g.append("<text x=\"").append(js(L - 8)).append("\" y=\"").append(js(y.applyAsDouble(t) + 4))
                    .append("\" text-anchor=\"end\" ").append(font).append('>').append(fmt(t)).append("</text>");
        }
        StringBuilder bars = new StringBuilder();
        for (int i = 0; i < weeks.size(); i++) {
            Map<String, Object> w = weeks.get(i);
            double main = Num.d(w.get("main"));
            double x = L + i * bw + bw * 0.18;
            double wd = bw * 0.64;
            double hm = y.applyAsDouble(0) - y.applyAsDouble(main);
            bars.append("<g class=\"chart-col\"><rect class=\"chart-bar\" style=\"--i:").append(i).append("\" x=\"").append(js(x))
                    .append("\" y=\"").append(js(y.applyAsDouble(main))).append("\" width=\"").append(js(wd))
                    .append("\" height=\"").append(js(Math.max(0, hm))).append("\" fill=\"var(--accent)\" rx=\"2\"><title>")
                    .append(esc(fds(w.get("d")))).append(": ").append(fmt(main)).append("</title></rect>\n        <text x=\"")
                    .append(js(x + wd / 2)).append("\" y=\"").append(js(H - 10)).append("\" text-anchor=\"middle\" ")
                    .append(font).append('>').append(fds(w.get("d"))).append("</text></g>");
        }
        return "<svg viewBox=\"0 0 " + js(W) + " " + js(H) + "\" width=\"100%\" height=\"220\" preserveAspectRatio=\"xMidYMid meet\" role=\"img\" aria-label=\"Weekly beneficiaries screened\">"
                + g + bars + "</svg>";
    }

}
