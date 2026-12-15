package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.service.GeoExplanations;
import com.iemr.tbmja.web.Explanation;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The explanation objects follow the agreed format: summary set, all metric keys present, no empty or marked-up text. */
class TbExplanationsTest {

    private static final List<String> METRIC_KEYS = List.of("id", "label", "meaning", "recordsCounted", "formula", "numerator",
            "denominator", "dateRule", "filterRules", "eligibility", "rounding", "missingValues", "zeroDenominator");

    private static Map<String, Map<String, Object>> all() {
        TbDiseaseProgram tb = new TbDiseaseProgram(null, null, null);
        Map<String, Map<String, Object>> m = new LinkedHashMap<>();
        for (String v : List.of("outcomes", "indicators", "matrix", "unscreened", "weekly", "analysis",
                "registrations", "households", "coverage", "village-summary", "breakdown", "followup")) {
            m.put(v, tb.explanation(v));
        }
        m.put("camps", GeoExplanations.camps());
        m.put("geo", GeoExplanations.geo());
        return m;
    }

    @Test
    void everyExplanationFollowsTheFormat() {
        all().forEach((view, e) -> {
            assertNotNull(e, view);
            assertTrue(e.get("summary") instanceof String s && !s.isBlank(), view + " summary");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> metrics = (List<Map<String, Object>>) e.get("metrics");
            assertFalse(metrics.isEmpty(), view);
            Set<Object> ids = new HashSet<>();
            for (Map<String, Object> m : metrics) {
                assertEquals(METRIC_KEYS, List.copyOf(m.keySet()), view);
                assertTrue(ids.add(m.get("id")), view + " duplicate id " + m.get("id"));
                for (Object v : m.values()) checkText(view, v);
                if (m.get("numerator") != null) assertEquals("Returned as null (shown as —), not 0.", m.get("zeroDenominator"), view);
            }
            checkText(view, e.get("formula"));
            checkText(view, e.get("source"));
        });
    }

    private static void checkText(String view, Object v) {
        if (v == null) return;
        String s = (String) v;
        assertFalse(s.isBlank(), view + " empty text");
        assertFalse(s.contains("<") || s.contains("**") || s.contains("`"), view + " markup: " + s);
    }

    @Test
    void everyFollowUpListHasItsLogic() {
        for (TbIndicatorService.Gap g : TbIndicatorService.GAPS) {
            TbIndicatorService.GapLogic l = TbIndicatorService.GAP_LOGIC.get(g.key());
            assertNotNull(l, g.key());
            for (Object v : l.toMap().values()) assertNotNull(v, g.key());
            assertFalse(l.conditions().isEmpty(), g.key());
            for (String c : l.conditions()) checkText(g.key(), c);
        }
        assertEquals("2.0 − 3.0", TbIndicatorService.GAP_LOGIC.get("noTx").formula());
        assertEquals("4.1 − 5.0", TbIndicatorService.GAP_LOGIC.get("noDrtbTx").formula());
    }

    @Test
    @SuppressWarnings("unchecked")
    void followUpLogicIsInTheExplanation() {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> x : (List<Map<String, Object>>) TbExplanations.followup().get("metrics")) {
            byId.put(String.valueOf(x.get("id")), x);
        }
        for (TbIndicatorService.Gap g : TbIndicatorService.GAPS) {
            TbIndicatorService.GapLogic l = TbIndicatorService.GAP_LOGIC.get(g.key());
            Map<String, Object> count = byId.get("lists." + g.key() + ".count");
            assertNotNull(count, g.key());
            assertEquals(l.formula(), count.get("formula"), g.key());
            assertTrue(String.valueOf(count.get("meaning")).contains(l.sheetBasis()), g.key());
            for (String c : l.conditions()) assertTrue(String.valueOf(count.get("eligibility")).contains(c), g.key());
            Map<String, Object> ageing = byId.get("lists." + g.key() + ".ageing");
            assertEquals(l.ageingRule(), ageing.get("meaning"), g.key());
            assertNotNull(ageing.get("formula"), g.key());
        }
        assertTrue(String.valueOf(byId.get("lists.noTx.ageing").get("formula")).contains("tbPositiveDate"));
        assertNotNull(byId.get("lists.ageingFrom"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void followUpTextExplainsBothDateModes() {
        for (Map<String, Object> x : (List<Map<String, Object>>) TbExplanations.followup().get("metrics")) {
            String id = String.valueOf(x.get("id"));
            for (String k : List.of("recordsCounted", "dateRule")) {
                Object v = x.get(k);
                if (v == null) continue;
                String s = String.valueOf(v);
                if (!s.contains("screening visit")) continue;
                // screening mode keeps the in-period screening rule, registration mode says any screening date
                assertTrue(s.contains("selected dates") || s.contains("selected date range"), id + " " + k + ": " + s);
                assertTrue(s.contains("dateBasis=registration") && s.contains("any date"), id + " " + k + ": " + s);
            }
            if (id.endsWith(".count")) {
                assertTrue(String.valueOf(x.get("eligibility")).contains("on any date"), id);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void staleTeamsIsDescribedByTheRecordedSyncTime() {
        Map<String, Object> stale = null;
        for (Map<String, Object> x : (List<Map<String, Object>>) GeoExplanations.camps().get("metrics")) {
            if ("sync.staleTeams".equals(x.get("id"))) stale = x;
        }
        assertNotNull(stale);
        String meaning = String.valueOf(stale.get("meaning"));
        // CampService.syncInfo compares the team's last recorded sync time; it does not check the camp data itself
        assertTrue(meaning.contains("last recorded sync"), meaning);
        assertFalse(meaning.contains("data is not on the central server yet"), meaning);
        // hoursSince cuts to whole hours and the check is hours > staleHours
        assertTrue(meaning.contains("whole hours") && meaning.contains("24 hours 30 minutes ago is still OK"), meaning);
        // the sync time is read from the nightly reporting copy (SyncService.lastSyncByVan), so it can lag
        String date = String.valueOf(stale.get("dateRule"));
        assertTrue(date.contains("nightly reporting copy") && date.contains("lag"), date);
    }

    @Test
    void indicatorIdsAreTheIndicatorCodes() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> metrics = (List<Map<String, Object>>) TbExplanations.indicators().get("metrics");
        Set<Object> ids = new HashSet<>();
        for (Map<String, Object> m : metrics) ids.add(m.get("id"));
        for (TbIndicatorService.Indicator i : TbIndicatorService.INDICATORS) assertTrue(ids.contains(i.code()), i.code());
    }

    @Test
    void outcomeIdsAreTheOutcomeKeys() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> metrics = (List<Map<String, Object>>) TbExplanations.outcomes().get("metrics");
        Set<Object> ids = new HashSet<>();
        for (Map<String, Object> m : metrics) ids.add(m.get("id"));
        Set<Object> keys = new HashSet<>(TbScreeningService.shapeOutcomes(Map.of()).keySet());
        keys.add("sputumCollected");
        keys.add("households");
        for (String k : TbScreeningService.CHANGE_KEYS) keys.add("change." + k);
        keys.addAll(List.of("tbFound.bacteriologicallyConfirmed", "tbFound.rifampicinResistant", "tbFound.clinicallyDiagnosed"));
        assertEquals(keys, ids);
    }

    @Test
    void attachCopiesAndLeavesTheResponseAlone() {
        Map<String, Object> response = new LinkedHashMap<>(Map.of("a", 1));
        Object out = Explanation.attach(response, Map.of("summary", "x"));
        assertEquals(Map.of("a", 1), response);
        assertEquals(Map.of("a", 1, "explanation", Map.of("summary", "x")), out);
        assertSame(response, Explanation.attach(response, null));
    }
}
