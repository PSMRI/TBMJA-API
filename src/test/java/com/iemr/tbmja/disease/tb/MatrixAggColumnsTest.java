package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.support.DashCache;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The matrix's sheet-base columns (xpres, sympt_next, f_sympt) come with AMRIT-DB's dbreporting migration, so
 * matrixAgg reads tbmja_agg_matrix_day directly, with no column check first.
 */
class MatrixAggColumnsTest {

    private final List<String> seen = new ArrayList<>();

    private TbScreeningService tb() {
        NativeQueryRepository db = mock(NativeQueryRepository.class);
        when(db.iemr(anyString(), any())).thenAnswer(inv -> {
            seen.add(inv.getArgument(0));
            return List.of(Map.of("scr_ALL", 5L));
        });
        Reporting reporting = mock(Reporting.class);
        when(reporting.aggWhere(any(), anyString(), any())).thenReturn("");
        when(reporting.table(anyString())).thenAnswer(inv -> "db_reporting." + inv.getArgument(0));
        return new TbScreeningService(db, mock(GeoService.class), mock(DashCache.class), reporting);
    }

    @Test
    void theAggregateIsReadWithoutAColumnCheck() {
        Map<String, Object> row = tb().matrixAgg(new Filters());
        assertNotNull(row);
        assertEquals(5L, row.get("scr_ALL"));
        assertEquals(1, seen.size());
        assertTrue(seen.get(0).contains("FROM db_reporting.tbmja_agg_matrix_day a"), seen.get(0));
        assertTrue(seen.get(0).contains("a.xpres = 1 OR a.f_sympt = 1"), seen.get(0));
    }
}
