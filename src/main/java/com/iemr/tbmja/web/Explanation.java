package com.iemr.tbmja.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The optional {@code explanation} object a dashboard response carries for the UI's info button: what the
 * chart shows ({@code summary}, required), an overall {@code formula} and {@code source}, and one
 * {@code metrics} entry per value (bar, slice, KPI). Every metric key is always present; a key that does
 * not apply is null, never an empty string. Text is plain (no HTML or markdown) and names no tables or SQL.
 */
public final class Explanation {

    /** Response key. */
    public static final String KEY = "explanation";

    // Shared wording, so the same rule reads the same on every endpoint.
    public static final String ROUND_COUNT = "Whole number; no rounding.";
    public static final String ROUND_PCT = "Rounded to 1 decimal place.";
    public static final String DATES_DEFAULT = " If no dates are selected, the last 30 days are used.";
    public static final String GEO_FILTERS = "Selected state, district, block/TU, PHI and village, matched on the person's "
            + "permanent address village, plus the selected camp team and camp status, if any.";
    public static final String ZERO_DEN = "Returned as null (shown as —), not 0.";

    private Explanation() {
    }

    /** The explanation object. */
    public static Map<String, Object> of(String summary, String formula, String source, List<Metric> metrics) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("summary", summary);
        m.put("formula", formula);
        m.put("source", source);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Metric x : metrics) list.add(x.toMap());
        m.put("metrics", list);
        return m;
    }

    /**
     * A copy of a response map with {@code explanation} added at the top level; the response itself is not
     * changed (it may be a cached map). Null explanation: the response is returned as it is.
     */
    public static Object attach(Object response, Map<String, Object> explanation) {
        if (explanation == null || !(response instanceof Map<?, ?> map)) return response;
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue());
        out.put(KEY, explanation);
        return out;
    }

    public static Metric metric(String id, String label) {
        return new Metric(id, label);
    }

    /** One value of the chart. Setters return this; unset keys stay null. */
    public static final class Metric {
        private final String id;
        private final String label;
        private String meaning;
        private String recordsCounted;
        private String formula;
        private String numerator;
        private String denominator;
        private String dateRule;
        private String filterRules;
        private String eligibility;
        private String rounding;
        private String missingValues;
        private String zeroDenominator;

        private Metric(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public Metric meaning(String v) { meaning = v; return this; }
        public Metric recordsCounted(String v) { recordsCounted = v; return this; }
        public Metric formula(String v) { formula = v; return this; }
        public Metric numerator(String v) { numerator = v; return this; }
        public Metric denominator(String v) { denominator = v; return this; }
        public Metric dateRule(String v) { dateRule = v; return this; }
        public Metric filterRules(String v) { filterRules = v; return this; }
        public Metric eligibility(String v) { eligibility = v; return this; }
        public Metric rounding(String v) { rounding = v; return this; }
        public Metric missingValues(String v) { missingValues = v; return this; }
        public Metric zeroDenominator(String v) { zeroDenominator = v; return this; }

        /** A plain count: no formula, numerator, denominator or zero-denominator rule, whole-number rounding. */
        public Metric count() {
            formula = null;
            numerator = null;
            denominator = null;
            zeroDenominator = null;
            rounding = ROUND_COUNT;
            return this;
        }

        /** A percentage: part ÷ whole × 100, 1 decimal, null on a zero denominator. */
        public Metric percent(String formula, String numerator, String denominator) {
            this.formula = formula;
            this.numerator = numerator;
            this.denominator = denominator;
            this.rounding = ROUND_PCT;
            this.zeroDenominator = ZERO_DEN;
            return this;
        }

        public String id() {
            return id;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("label", label);
            m.put("meaning", meaning);
            m.put("recordsCounted", recordsCounted);
            m.put("formula", formula);
            m.put("numerator", numerator);
            m.put("denominator", denominator);
            m.put("dateRule", dateRule);
            m.put("filterRules", filterRules);
            m.put("eligibility", eligibility);
            m.put("rounding", rounding);
            m.put("missingValues", missingValues);
            m.put("zeroDenominator", zeroDenominator);
            return m;
        }
    }
}
