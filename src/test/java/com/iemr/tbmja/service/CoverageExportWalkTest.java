package com.iemr.tbmja.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The card-list export walk: every row of a short list, the first {@code max} rows of a longer one. */
class CoverageExportWalkTest {

    /** A list of {@code n} rows, served {@code size} per page with cursors "1", "2", ...; {@code count} as the card. */
    private static Function<String, Map<String, Object>> pages(int n, int size, long count, List<String> asked) {
        return after -> {
            asked.add(after);
            int start = after == null ? 0 : Integer.parseInt(after) * size;
            List<Map<String, Object>> rows = new ArrayList<>();
            for (int i = start; i < Math.min(n, start + size); i++) rows.add(Map.of("id", i + 1));
            Map<String, Object> paging = new HashMap<>();
            paging.put("nextCursor", start + size < n ? String.valueOf(start / size + 1) : null);
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("level", "villages");
            page.put("count", count);
            page.put("paging", paging);
            page.put("rows", rows);
            return page;
        };
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rowsOf(Map<String, Object> out) {
        return (List<Map<String, Object>>) out.get("rows");
    }

    @Test
    void aShortListIsWalkedWhole() {
        List<String> asked = new ArrayList<>();
        Map<String, Object> out = CoverageService.walk(pages(23, 10, 23, asked), 50);
        assertEquals(23, rowsOf(out).size());
        assertEquals(23L, out.get("total"));
        assertEquals(false, out.get("truncated"));
        assertEquals("villages", out.get("level"), "the first page's keys stay");
        assertFalse(out.containsKey("paging"));
        assertEquals(3, asked.size());
        assertNull(asked.get(0));
    }

    @Test
    void exactlyTheCapWithNoMoreIsWhole() {
        Map<String, Object> out = CoverageService.walk(pages(50, 10, 50, new ArrayList<>()), 50);
        assertEquals(50, rowsOf(out).size());
        assertEquals(false, out.get("truncated"));
        assertEquals(50L, out.get("total"));
    }

    @Test
    void aLongerListStopsAtTheCapAndReadsNoFurther() {
        List<String> asked = new ArrayList<>();
        Map<String, Object> out = CoverageService.walk(pages(1000, 10, 1000, asked), 45);
        assertEquals(45, rowsOf(out).size());
        assertEquals(45, rowsOf(out).get(44).get("id"));
        assertEquals(true, out.get("truncated"));
        assertEquals(1000L, out.get("total"));
        assertEquals(5, asked.size(), "pages past the cap are not read");
    }

    @Test
    void theCapOnAPageBoundaryWithMorePagesIsTruncated() {
        Map<String, Object> out = CoverageService.walk(pages(60, 10, 60, new ArrayList<>()), 50);
        assertEquals(50, rowsOf(out).size());
        assertEquals(true, out.get("truncated"));
    }

    @Test
    void anOlderCountBelowTheRowsGivesALowerBound() {
        // the card count was cached at 40, the list now has 70 rows
        Map<String, Object> out = CoverageService.walk(pages(70, 10, 40, new ArrayList<>()), 50);
        assertEquals(true, out.get("truncated"));
        assertEquals(51L, out.get("total"), "at least one row more than were sent");
        assertEquals(false, out.get("totalExact"), "a cut list's total is an estimate");
        Map<String, Object> whole = CoverageService.walk(pages(30, 10, 20, new ArrayList<>()), 50);
        assertEquals(30L, whole.get("total"));
        assertEquals(true, whole.get("totalExact"));
        assertEquals(false, whole.get("truncated"));
        // the card count was cached at 90, the list now ends at 30: read to its end, the rows decide
        Map<String, Object> shrunk = CoverageService.walk(pages(30, 10, 90, new ArrayList<>()), 50);
        assertEquals(30L, shrunk.get("total"));
        assertEquals(true, shrunk.get("totalExact"));
        assertEquals(false, shrunk.get("truncated"));
    }

    @Test
    void aPageWithoutRowsOrPagingEndsTheWalk() {
        Map<String, Object> out = CoverageService.walk(after -> new LinkedHashMap<>(Map.of("count", 0L)), 50);
        assertTrue(rowsOf(out).isEmpty());
        assertEquals(0L, out.get("total"));
        assertEquals(false, out.get("truncated"));
    }
}
