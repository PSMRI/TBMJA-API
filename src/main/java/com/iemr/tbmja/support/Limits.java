package com.iemr.tbmja.support;

import java.util.LinkedHashMap;
import java.util.Map;

/** Row caps and paging helpers (limits.js). */
public final class Limits {

    public static final int STATES = 80;
    public static final int DISTRICTS = 400;
    public static final int TUS = 400;
    public static final int FACILITIES = 400;
    public static final int VILLAGES = 500;
    public static final int SHEET = 20;
    public static final int WEEKLY_WEEKS = 16;
    public static final int BENEFICIARIES = 20;
    /**
     * Most rows one list page may hold: an export (DB-10) reads the whole list as one page, one row more than
     * the export cap so the same query that gives the rows also says whether the list is longer.
     */
    public static final int EXPORT_PAGE = com.iemr.tbmja.web.Export.MAX_ROWS + 1;

    private Limits() {
    }

    /** page / size / offset after clamping. */
    public record Window(int page, int size, int offset) { }

    public static Window pageWindow(Object page, Object size, int maxSize, int defaultSize) {
        int sz = Num.i(size);
        int s = Math.min(maxSize, Math.max(1, sz > 0 ? sz : defaultSize));
        int p = Math.max(0, (int) Math.floor(Num.d(page)));
        return new Window(p, s, p * s);
    }

    /** {page,size,total,pages,offset,hasMore} — same keys the client reads. */
    public static Map<String, Object> pageMeta(Object page, Object size, Object total) {
        int s = Math.max(1, Num.i(size) > 0 ? Num.i(size) : 1);
        long t = Math.max(0, Num.l(total));
        long pages = t > 0 ? (long) Math.ceil((double) t / s) : 0;
        long p = pages > 0 ? Math.min(Math.max(0, (long) Math.floor(Num.d(page))), pages - 1) : 0;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("page", p);
        m.put("size", s);
        m.put("total", t);
        m.put("pages", pages);
        m.put("offset", p * s);
        m.put("hasMore", p + 1 < pages);
        return m;
    }
}
