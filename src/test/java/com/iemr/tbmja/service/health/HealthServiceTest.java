package com.iemr.tbmja.service.health;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The dashboard object of GET /health: DOWN when the data is stale or the nightly refresh failed or is stuck. */
class HealthServiceTest {

    private static Map<String, Object> run(String status, long runMinutes, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", 16L);
        m.put("status", status);
        m.put("startedAt", "2026-12-11 02:00:00");
        m.put("finishedAt", "RUNNING".equals(status) ? null : "2026-12-11 02:25:00");
        m.put("durationMs", "RUNNING".equals(status) ? null : 1_500_000L);
        m.put("error", error);
        m.put("runMinutes", runMinutes);
        return m;
    }

    @Test
    void lastRunSucceededAndDataIsFreshIsUp() {
        Map<String, Object> d = HealthService.evaluate(run("SUCCESS", 400, null), "2026-12-11 02:00:00", 400L, 26, 180);
        assertEquals("UP", d.get("status"));
        assertEquals("OK", d.get("severity"));
        assertEquals("2026-12-11 02:00:00", d.get("dataAsOf"));
        assertEquals(6.7, d.get("dataAgeHours"));
        assertEquals(26, d.get("staleAfterHours"));
        @SuppressWarnings("unchecked")
        Map<String, Object> last = (Map<String, Object>) d.get("lastRun");
        assertEquals("SUCCESS", last.get("status"));
        assertFalse(last.containsKey("error"));
    }

    @Test
    void lastRunFailedIsDownEvenWhenOlderDataIsStillShown() {
        Map<String, Object> d = HealthService.evaluate(run("FAILED", 30, "tbmja_agg_screen_day: Lock wait timeout exceeded"),
                "2026-12-10 02:00:00", 1470L, 26, 180);
        assertEquals("DOWN", d.get("status"));
        assertEquals("CRITICAL", d.get("severity"));
        assertTrue(((String) d.get("message")).startsWith("Last data refresh failed"), (String) d.get("message"));
        @SuppressWarnings("unchecked")
        Map<String, Object> last = (Map<String, Object>) d.get("lastRun");
        assertEquals("tbmja_agg_screen_day", last.get("failedStep"));
        // the database error text is not shown on the public endpoint
        assertFalse(d.toString().contains("Lock wait"));
    }

    @Test
    void dataOlderThanTheLimitIsDownAsStale() {
        Map<String, Object> d = HealthService.evaluate(run("SUCCESS", 3000, null), "2026-12-09 02:00:00", 27 * 60L + 1, 26, 180);
        assertEquals("DOWN", d.get("status"));
        assertTrue(((String) d.get("message")).startsWith("Data is stale"), (String) d.get("message"));
    }

    @Test
    void aRunningRefreshIsUpUntilItRunsTooLong() {
        assertEquals("UP", HealthService.evaluate(run("RUNNING", 30, null), "2026-12-10 02:00:00", 1470L, 26, 180).get("status"));
        Map<String, Object> stuck = HealthService.evaluate(run("RUNNING", 181, null), "2026-12-10 02:00:00", 1470L, 26, 180);
        assertEquals("DOWN", stuck.get("status"));
        assertTrue(((String) stuck.get("message")).contains("running for 181 minutes"), (String) stuck.get("message"));
    }

    @Test
    void noSuccessfulRunEverIsDown() {
        Map<String, Object> d = HealthService.evaluate(null, null, null, 26, 180);
        assertEquals("DOWN", d.get("status"));
        assertEquals("No successful data refresh yet", d.get("message"));
        assertNull(d.get("dataAsOf"));
        assertNull(d.get("lastRun"));
    }

    @Test
    void failedStepIsTheTextBeforeTheMessage() {
        assertEquals("swap", HealthService.failedStep("swap: Table 'x' doesn't exist"));
        assertNull(HealthService.failedStep(null));
        assertNull(HealthService.failedStep("no step"));
    }
}
