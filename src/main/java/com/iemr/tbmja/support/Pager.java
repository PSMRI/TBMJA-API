package com.iemr.tbmja.support;

import com.iemr.tbmja.web.PageSupport;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One page of a list built in memory (the breakdown's areas, the camps): {@code page} is 1-based and
 * {@code pageSize} 1 to {@link #MAX_PAGE_SIZE}, as /api/dashboard/geo/list takes them. Without the parameters the
 * first {@link #DEFAULT_PAGE_SIZE} rows are served, so a large area never sends every row at once.
 */
public record Pager(int page, int pageSize) {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 500;

    /** From the request parameters ("" or null = default); 400 bad-page / bad-page-size when not a valid number. */
    public static Pager of(String page, String pageSize) {
        int size = blank(pageSize) ? DEFAULT_PAGE_SIZE : number(pageSize, "bad-page-size");
        if (size < 1 || size > MAX_PAGE_SIZE) throw new PageSupport.ApiError(400, "bad-page-size");
        int pg = blank(page) ? 1 : number(page, "bad-page");
        if (pg < 1) throw new PageSupport.ApiError(400, "bad-page");
        return new Pager(pg, size);
    }

    /** The rows of this page (empty past the end). */
    public <T> List<T> slice(List<T> all) {
        long from = (long) (page - 1) * pageSize;
        if (all == null || from >= all.size()) return List.of();
        return all.subList((int) from, (int) Math.min(all.size(), from + pageSize));
    }

    /** {"page", "pageSize", "total", "pages", "hasMore"} for a list of {@code total} rows. */
    public Map<String, Object> meta(long total) {
        long pages = total <= 0 ? 0 : (total + pageSize - 1) / pageSize;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("page", page);
        m.put("pageSize", pageSize);
        m.put("total", total);
        m.put("pages", pages);
        m.put("hasMore", page < pages);
        return m;
    }

    /**
     * A copy of {@code body} with its list {@code listKey} cut to this page and a {@code pagingKey} block
     * ({@link #meta}) for the whole list. {@code body} itself is not changed; returned as is when it has no such list
     * (null, or the list is null because the figures are unknown).
     */
    public Map<String, Object> page(Map<String, Object> body, String listKey, String pagingKey) {
        if (body == null || !(body.get(listKey) instanceof List<?> all)) return body;
        Map<String, Object> out = new LinkedHashMap<>(body);
        out.put(listKey, slice(all));
        out.put(pagingKey, meta(all.size()));
        return out;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static int number(String s, String error) {
        String t = s.trim();
        if (!t.matches("\\d{1,9}")) throw new PageSupport.ApiError(400, error);
        return Integer.parseInt(t);
    }
}
