package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.Filters;

/** Person ids past 2^53 (e.g. 105100000000031582) must reach the profile lookup unrounded. */
class BeneficiaryIdPrecisionTest {

    private static final long BIG = 105100000000031582L;

    @Test
    void bigIdsStayExact() {
        assertEquals(BIG, TbScreeningService.idOut("105100000000031582"));
        assertEquals(BIG, TbScreeningService.idOut(" 105100000000031582 "));
        assertEquals(BIG, TbScreeningService.idOut(BIG));
        assertEquals(BIG, TbScreeningService.idOut(BigInteger.valueOf(BIG)));
        assertEquals(BIG, TbScreeningService.idOut(new BigDecimal("105100000000031582")));
    }

    @Test
    void smallIdsAsBefore() {
        assertEquals(42L, TbScreeningService.idOut("42"));
        assertEquals(42L, TbScreeningService.idOut(42));
        assertEquals(42L, TbScreeningService.idOut(42.0));
        assertNull(TbScreeningService.idOut(null));
        assertNull(TbScreeningService.idOut("abc"));
    }

    @Test
    void newestMatchesTheExactId() {
        List<Map<String, Object>> rows = List.of(
                Map.of("id_key", 105100000000031583L, "s__id", 2),
                Map.of("id_key", BIG, "s__id", 1));
        Map<String, Object> got = TbScreeningService.newest(rows, "s", "105100000000031582", "id");
        assertEquals(1, got.get("id"));
    }

    @Test
    void idsGoOutAsExactText() {
        assertEquals("105100000000031582", TbScreeningService.idText(BIG));
        assertEquals("105100000000031582", TbScreeningService.idText(BigInteger.valueOf(BIG)));
        assertEquals("105100000000031582", TbScreeningService.idText(new BigDecimal("105100000000031582")));
        assertEquals("105100000000031582", TbScreeningService.idText("105100000000031582"));
        assertEquals("42", TbScreeningService.idText(42));
        assertNull(TbScreeningService.idText(null));
    }

    @Test
    void listRowIdIsText() {
        TbScreeningService svc = org.mockito.Mockito.mock(TbScreeningService.class);
        java.util.Map<String, Object> raw = new java.util.LinkedHashMap<>();
        raw.put("id", BIG);
        raw.put("FirstName", "Sita");
        java.util.Map<String, Object> noId = new java.util.LinkedHashMap<>();
        noId.put("id", null);
        java.util.Map<String, Object> page = new java.util.LinkedHashMap<>();
        page.put("rows", List.of(raw, noId));
        page.put("total", 2L);
        org.mockito.Mockito.when(svc.beneficiaryList(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.any())).thenReturn(page);
        Map<String, Object> out = new TbDiseaseProgram(svc, null, null).beneficiaryListView(new Filters(), 0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) out.get("rows");
        assertEquals("105100000000031582", rows.get(0).get("id"));
        assertNull(rows.get(1).get("id"));
        assertEquals(2L, out.get("total"));
    }
}
