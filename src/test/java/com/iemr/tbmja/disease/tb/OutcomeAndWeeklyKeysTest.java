package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.dto.Filters;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Outcomes change / previous period and the weekly chart keys. */
class OutcomeAndWeeklyKeysTest {

    @Test
    void previousPeriodIsTheSameLengthJustBefore() {
        Filters F = new Filters();
        F.from = "2026-11-01";
        F.to = "2026-11-30";
        Filters prev = TbScreeningService.previousPeriod(F, LocalDate.of(2026, 12, 10));
        assertEquals("2026-10-02", prev.from);
        assertEquals("2026-10-31", prev.to);
        F.to = "";   // open end = up to today: 1 Nov .. 10 Dec is 40 days
        prev = TbScreeningService.previousPeriod(F, LocalDate.of(2026, 12, 10));
        assertEquals("2026-09-22", prev.from);
        assertEquals("2026-10-31", prev.to);
        F.from = "";   // dates=all
        assertNull(TbScreeningService.previousPeriod(F, LocalDate.of(2026, 12, 10)));
    }

    @Test
    void changeIsPercentOnThePreviousPeriod() {
        Map<String, Object> now = Map.of("screened", 1124L, "cxr", 100L, "presumptive", 50L, "tbDetected", 47L, "treated", 5L);
        Map<String, Object> before = Map.of("screened", 1000L, "cxr", 0L, "presumptive", 50L, "tbDetected", 48L, "treated", 4L);
        Map<String, Object> c = TbScreeningService.change(now, before);
        assertEquals(12.4, c.get("screened"));
        assertNull(c.get("cxr"));                 // nothing before
        assertEquals(0.0, c.get("presumptive"));
        assertEquals(-2.1, c.get("tbDetected"));
        assertEquals(25.0, c.get("treated"));
        Map<String, Object> none = TbScreeningService.change(now, null);
        for (String k : TbScreeningService.CHANGE_KEYS) assertNull(none.get(k));
    }

    @Test
    void weekRowsStartOnMondayAndMarkTheCurrentWeek() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("weekStart", LocalDate.of(2026, 12, 9));   // a Wednesday
        r.put("n", 150L);
        r.put("cxr", 120L);
        r.put("presumptive", 90L);
        Map<String, Object> w = TbScreeningService.weekRow(r);
        assertEquals("2026-12-09", w.get("d"));
        assertEquals("2026-12-07", w.get("date"));
        assertEquals(150L, w.get("screened"));
        assertEquals(120L, w.get("cxr"));
        assertEquals(90L, w.get("presumptive"));
        Map<String, Object> old = new LinkedHashMap<>(w);
        old.put("date", "2026-11-30");
        List<Map<String, Object>> marked = TbScreeningService.markPartial(List.of(old, w), LocalDate.of(2026, 12, 10));
        assertEquals(false, marked.get(0).get("partial"));
        assertEquals(true, marked.get(1).get("partial"));
    }
}
