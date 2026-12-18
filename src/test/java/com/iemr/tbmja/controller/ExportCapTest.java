package com.iemr.tbmja.controller;

import com.iemr.tbmja.disease.DiseaseProgram;
import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.web.Export;
import com.iemr.tbmja.web.PageSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The exports hold at most the first 50,000 rows of a longer list, and their headers say whether the file is whole. */
class ExportCapTest {

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) out.add(Map.of("id", i));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static ResponseEntity<Object> beneficiaryExport(int rowsOnPage, long total) {
        PageSupport pages = mock(PageSupport.class);
        when(pages.scopedFilters(any())).thenReturn(new Filters());
        when(pages.api(any(), any())).thenAnswer(inv -> (ResponseEntity<Object>) ((Supplier<Object>) inv.getArgument(1)).get());
        DiseaseProgram program = mock(DiseaseProgram.class);
        when(program.code()).thenReturn("tb");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rows", rows(rowsOnPage));
        data.put("total", total);
        when(program.beneficiaryListView(any(), anyInt(), anyInt())).thenReturn(data);
        BeneficiaryController c = new BeneficiaryController(pages, new DiseaseRegistry(List.of(program)),
                mock(TbScreeningService.class), null, null);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setParameter("format", "csv");
        return c.list(req, null);
    }

    private static int csvRows(ResponseEntity<Object> r) {
        return new String((byte[]) r.getBody(), StandardCharsets.UTF_8).split("\r\n").length - 1;
    }

    @Test
    void aLongBeneficiaryListExportsItsFirstRowsInsteadOfARefusal() {
        // the page reads one row past the cap: that row says the list is longer
        ResponseEntity<Object> r = beneficiaryExport(BeneficiaryController.EXPORT_MAX + 1, 70_000);
        assertEquals(200, r.getStatusCode().value());
        assertEquals("70000", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals("false", r.getHeaders().getFirst(Export.TOTAL_EXACT), "a cut list's total is the count: an estimate");
        assertEquals("50000", r.getHeaders().getFirst(Export.EXPORTED_ROWS));
        assertEquals("true", r.getHeaders().getFirst(Export.TRUNCATED));
        assertEquals(50_000, csvRows(r));
    }

    @Test
    void aShortBeneficiaryListIsExportedWhole() {
        ResponseEntity<Object> r = beneficiaryExport(3, 3);
        assertEquals("3", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals("3", r.getHeaders().getFirst(Export.EXPORTED_ROWS));
        assertEquals("true", r.getHeaders().getFirst(Export.TOTAL_EXACT));
        assertEquals("false", r.getHeaders().getFirst(Export.TRUNCATED));
        assertEquals(3, csvRows(r));
    }

    @Test
    void aShortPageEndsTheListWhateverTheCountSaid() {
        // the count said 9, the list ended at 3 rows: the file is the whole list
        ResponseEntity<Object> r = beneficiaryExport(3, 9);
        assertEquals("3", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals("false", r.getHeaders().getFirst(Export.TRUNCATED));
    }

    @Test
    void aStaleLowCountDoesNotHideATruncation() {
        // the count was read before a reporting swap (50,000); the page, after it, has more rows
        ResponseEntity<Object> r = beneficiaryExport(BeneficiaryController.EXPORT_MAX + 1, 50_000);
        assertEquals("true", r.getHeaders().getFirst(Export.TRUNCATED));
        assertEquals("50001", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals("false", r.getHeaders().getFirst(Export.TOTAL_EXACT));
        assertEquals("50000", r.getHeaders().getFirst(Export.EXPORTED_ROWS));
        assertEquals(50_000, csvRows(r));
    }

    @Test
    void aStaleHighCountDoesNotFakeATruncation() {
        // the count said 70,000 (old generation); the list now holds exactly the cap: the file is the whole list
        ResponseEntity<Object> r = beneficiaryExport(BeneficiaryController.EXPORT_MAX, 70_000);
        assertEquals("false", r.getHeaders().getFirst(Export.TRUNCATED));
        assertEquals("50000", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals(50_000, csvRows(r));
    }

    @Test
    void theExportReadsOnePageOfOneRowPastTheCap() {
        assertEquals(Export.MAX_ROWS + 1, com.iemr.tbmja.support.Limits.EXPORT_PAGE);
    }

    @Test
    void theCapIsTheSameForEveryExport() {
        assertEquals(50_000, Export.MAX_ROWS);
        assertEquals(Export.MAX_ROWS, BeneficiaryController.EXPORT_MAX);
        assertEquals(Export.MAX_ROWS, DiseaseDashboardController.EXPORT_MAX);
        assertEquals(Export.MAX_ROWS, com.iemr.tbmja.service.CoverageService.EXPORT_MAX);
    }

    @Test
    void firstRowsCutsOnlyALongerList() {
        List<Map<String, Object>> few = rows(10);
        assertSame(few, Export.firstRows(few));
        assertEquals(Export.MAX_ROWS, Export.firstRows(rows(Export.MAX_ROWS)).size());
        List<Map<String, Object>> cut = Export.firstRows(rows(Export.MAX_ROWS + 1));
        assertEquals(Export.MAX_ROWS, cut.size());
        assertEquals(1, cut.get(0).get("id"));
    }

    @Test
    void aTotalBelowTheRowsSentIsRaisedToThem() {
        ResponseEntity<Object> r = Export.file("csv", "x", List.of(new Export.Column("ID", "id")), rows(4), 2);
        assertEquals("4", r.getHeaders().getFirst(Export.TOTAL_ROWS));
        assertEquals("false", r.getHeaders().getFirst(Export.TRUNCATED));
    }
}
