package com.iemr.tbmja.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.iemr.tbmja.disease.DiseaseProgram;
import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.web.PageSupport;

/**
 * GET /api/camps: the mop-up coverage ignores the camp-status limit. With campStatus=ONGOING the camp windows hold
 * only ongoing camps, so a finished village would be left out of its own coverage if they were passed on.
 */
class CampControllerMopUpFiltersTest {

    private static Filters ongoingOnly() {
        Filters f = new Filters();
        f.state = "1";
        f.district = "1";
        f.team = "403";
        f.from = "2026-11-01";
        f.to = "2026-11-30";
        f.campStatus = "ONGOING";
        f.campWindows = new ArrayList<>(List.of(new Filters.CampWindow(403, 5821, "2026-11-28", "2026-11-30")));
        return f;
    }

    @Test
    void mopUpFiltersDropOnlyTheCampStatusLimit() {
        Filters f = ongoingOnly();
        Filters m = CampController.mopUpFilters(f);
        assertEquals("", m.campStatus);
        assertNull(m.campWindows);
        assertEquals("1", m.state);
        assertEquals("1", m.district);
        assertEquals("403", m.team);
        assertEquals("2026-11-01", m.from);
        assertEquals("2026-11-30", m.to);
        // the camp list itself keeps its limit
        assertEquals("ONGOING", f.campStatus);
        assertNotNull(f.campWindows);
    }

    @Test
    @SuppressWarnings("unchecked")
    void bothMopUpCallbacksGetTheStatusFreeFilters() {
        Filters f = ongoingOnly();
        PageSupport pages = mock(PageSupport.class);
        when(pages.scopedFilters(any())).thenReturn(f);
        when(pages.api(any(), any())).thenAnswer(inv -> ResponseEntity.ok(((Supplier<Object>) inv.getArgument(1)).get()));

        AtomicReference<Filters> countF = new AtomicReference<>();
        AtomicReference<Filters> listF = new AtomicReference<>();
        DiseaseProgram program = mock(DiseaseProgram.class);
        when(program.code()).thenReturn("tb");
        when(program.mopUpVillages(any(), any(), anyInt())).thenAnswer(inv -> {
            countF.set(inv.getArgument(0));
            return 1L;
        });
        when(program.mopUpVillageList(any(), any(), anyInt())).thenAnswer(inv -> {
            listF.set(inv.getArgument(0));
            return List.of();
        });

        AtomicReference<Filters> campListF = new AtomicReference<>();
        CampService camps = mock(CampService.class);
        when(camps.campList(any(), any(), any(), anyInt(), any())).thenAnswer(inv -> {
            campListF.set(inv.getArgument(0));
            BiFunction<Set<Integer>, Integer, Long> count = inv.getArgument(1);
            BiFunction<Set<Integer>, Integer, List<Map<String, Object>>> list = inv.getArgument(2);
            count.apply(Set.of(5821), 85);
            list.apply(Set.of(5821), 85);
            return new LinkedHashMap<String, Object>();
        });

        CampController c = new CampController(pages, camps, new DiseaseRegistry(List.of(program)), 85);
        assertEquals(200, c.list(new MockHttpServletRequest()).getStatusCode().value());

        assertEquals("ONGOING", campListF.get().campStatus, "the camp list keeps the status limit");
        for (Filters used : List.of(countF.get(), listF.get())) {
            assertNotNull(used);
            assertEquals("", used.campStatus);
            assertNull(used.campWindows);
            assertEquals("403", used.team);
            assertEquals("2026-11-01", used.from);
        }
    }
}
