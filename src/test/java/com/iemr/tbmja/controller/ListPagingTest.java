package com.iemr.tbmja.controller;

import com.iemr.tbmja.support.Pager;
import com.iemr.tbmja.web.PageSupport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Paging of the lists: Pager (breakdown, camps), the beneficiary list's pageSize and depth limit. */
class ListPagingTest {

    private static List<Integer> numbers(int n) {
        List<Integer> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) out.add(i);
        return out;
    }

    private static int status(Runnable r) {
        return assertThrows(PageSupport.ApiError.class, r::run).status;
    }

    @Test
    void withoutParametersTheFirstFiftyRowsAreServed() {
        Pager p = Pager.of("", null);
        assertEquals(new Pager(1, Pager.DEFAULT_PAGE_SIZE), p);
        List<Integer> page = p.slice(numbers(120));
        assertEquals(50, page.size());
        assertEquals(1, page.get(0));
        Map<String, Object> meta = p.meta(120);
        assertEquals(1, meta.get("page"));
        assertEquals(50, meta.get("pageSize"));
        assertEquals(120L, meta.get("total"));
        assertEquals(3L, meta.get("pages"));
        assertEquals(true, meta.get("hasMore"));
    }

    @Test
    void theLastPageIsShortAndPastTheEndIsEmpty() {
        assertEquals(List.of(101, 102, 103, 104, 105), Pager.of("3", "50").slice(numbers(105)));
        assertEquals(false, Pager.of("3", "50").meta(105).get("hasMore"));
        assertTrue(Pager.of("4", "50").slice(numbers(105)).isEmpty());
        assertTrue(Pager.of("1", "50").slice(List.of()).isEmpty());
        assertEquals(0L, Pager.of("1", "50").meta(0).get("pages"));
    }

    @Test
    void badPageParametersAre400() {
        assertEquals(400, status(() -> Pager.of("0", "50")));
        assertEquals(400, status(() -> Pager.of("-1", "50")));
        assertEquals(400, status(() -> Pager.of("abc", "50")));
        assertEquals(400, status(() -> Pager.of("1", "0")));
        assertEquals(400, status(() -> Pager.of("1", "501")));
        assertEquals(400, status(() -> Pager.of("1", "x")));
        assertEquals(500, Pager.of("1", "500").pageSize());
    }

    @Test
    void theBreakdownPagesItsRowsAndKeepsTheTotalsOfEveryArea() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 75; i++) rows.add(Map.of("id", String.valueOf(i)));
        Map<String, Object> totals = Map.of("areas", 75);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("level", "village");
        body.put("rows", rows);
        body.put("totals", totals);

        Map<String, Object> out = DiseaseDashboardController.paged(body, Pager.of("2", "50"));
        assertEquals(25, ((List<?>) out.get("rows")).size());
        assertEquals("51", ((Map<?, ?>) ((List<?>) out.get("rows")).get(0)).get("id"));
        assertEquals(totals, out.get("totals"), "totals are of every area, not the page");
        assertEquals("village", out.get("level"));
        assertEquals(75L, ((Map<?, ?>) out.get("paging")).get("total"));
        assertEquals(75, ((List<?>) body.get("rows")).size(), "the cached body is not changed");
    }

    @Test
    void theBeneficiaryListTakesAPageSizeAndStopsAtDeepPages() {
        assertEquals(20, BeneficiaryController.listPageSize("", 0), "default as before");
        assertEquals(100, BeneficiaryController.listPageSize("100", 0));
        assertEquals(400, status(() -> BeneficiaryController.listPageSize("101", 0)));
        assertEquals(400, status(() -> BeneficiaryController.listPageSize("0", 0)));
        assertEquals(400, status(() -> BeneficiaryController.listPageSize("ten", 0)));
        // page is 0-based: page 500 of 20 starts at row 10,000, the last allowed
        assertEquals(20, BeneficiaryController.listPageSize("", 500));
        PageSupport.ApiError deep = assertThrows(PageSupport.ApiError.class, () -> BeneficiaryController.listPageSize("", 501));
        assertEquals("page-too-deep", deep.getMessage());
        assertFalse(deep.status != 400);
    }

    private static List<Map<String, Object>> idRows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) rows.add(Map.of("id", i));
        return rows;
    }

    @Test
    void theMopUpVillagesArePagedAndTheCountStaysOfEveryVillage() {
        Map<String, Object> summary = Map.of("mopUp", 120L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("summary", summary);
        body.put("camps", List.of());
        body.put("mopUpVillages", idRows(120));

        Map<String, Object> first = Pager.of(null, null).page(body, "mopUpVillages", "mopUpPaging");
        assertEquals(50, ((List<?>) first.get("mopUpVillages")).size(), "default: the first 50");
        assertEquals(120L, ((Map<?, ?>) first.get("mopUpPaging")).get("total"));
        assertEquals(true, ((Map<?, ?>) first.get("mopUpPaging")).get("hasMore"));
        assertEquals(summary, first.get("summary"), "summary.mopUp counts every village");

        Map<String, Object> last = Pager.of("3", "50").page(body, "mopUpVillages", "mopUpPaging");
        assertEquals(20, ((List<?>) last.get("mopUpVillages")).size());
        assertEquals(101, ((Map<?, ?>) ((List<?>) last.get("mopUpVillages")).get(0)).get("id"));
        assertEquals(120, ((List<?>) body.get("mopUpVillages")).size(), "the body itself is not changed");
    }

    @Test
    void aMissingListIsLeftAsItIs() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mopUpVillages", null);
        Map<String, Object> out = Pager.of(null, null).page(body, "mopUpVillages", "mopUpPaging");
        assertTrue(out.containsKey("mopUpVillages"));
        assertEquals(null, out.get("mopUpVillages"));
        assertFalse(out.containsKey("mopUpPaging"), "no paging block when the list is unknown");
        assertEquals(null, Pager.of(null, null).page(null, "rows", "paging"));
    }

    @Test
    void theFollowUpPagesDistrictsAndTeamsSeparately() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lists", List.of(Map.of("key", "noSputum", "count", 999L)));
        body.put("byDistrict", idRows(30));
        body.put("teamBacklog", idRows(130));

        Map<String, Object> out = DiseaseDashboardController.pagedFollowUp(body, Pager.of(null, null), Pager.of("2", "100"));
        assertEquals(30, ((List<?>) out.get("byDistrict")).size(), "fewer than 50 districts: all of them");
        assertEquals(30L, ((Map<?, ?>) out.get("byDistrictPaging")).get("total"));
        assertEquals(false, ((Map<?, ?>) out.get("byDistrictPaging")).get("hasMore"));
        assertEquals(30, ((List<?>) out.get("teamBacklog")).size(), "page 2 of 100: teams 101-130");
        assertEquals(101, ((Map<?, ?>) ((List<?>) out.get("teamBacklog")).get(0)).get("id"));
        assertEquals(130L, ((Map<?, ?>) out.get("teamBacklogPaging")).get("total"));
        assertEquals(body.get("lists"), out.get("lists"), "the list counts are not paged");

        Map<String, Object> unknown = new LinkedHashMap<>();
        unknown.put("lists", List.of());
        unknown.put("byDistrict", null);
        unknown.put("teamBacklog", null);
        Map<String, Object> none = DiseaseDashboardController.pagedFollowUp(unknown, Pager.of(null, null), Pager.of(null, null));
        assertFalse(none.containsKey("byDistrictPaging"));
        assertFalse(none.containsKey("teamBacklogPaging"));
    }
}
