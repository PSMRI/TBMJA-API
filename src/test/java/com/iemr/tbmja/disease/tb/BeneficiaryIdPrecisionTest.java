package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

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
}
