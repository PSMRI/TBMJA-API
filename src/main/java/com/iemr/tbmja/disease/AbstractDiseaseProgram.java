package com.iemr.tbmja.disease;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.Limits;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Base class for all disease programmes (template method pattern).
 *
 * <p>This class holds the behaviour that is the same for every disease: combining tiles, building
 * the weekly chart, masking beneficiary names and paging. Subclasses only supply the
 * disease-specific data methods declared in {@link DiseaseProgram} and, when needed, override the
 * hook {@link #addDiseaseColumns(Map, Map)} to add their own beneficiary list columns.</p>
 */
public abstract class AbstractDiseaseProgram implements DiseaseProgram {

    private final String code;
    private final String displayName;

    protected AbstractDiseaseProgram(String code, String displayName) {
        this.code = code.toLowerCase();
        this.displayName = displayName;
    }

    @Override
    public final String code() {
        return code;
    }

    @Override
    public final String displayName() {
        return displayName;
    }

    @Override
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("name", displayName);
        return m;
    }

    // ------------------------------------------------------------------ template methods

    @Override
    public final Map<String, Object> coverageOverview(Filters f) {
        List<Object> r = Par.all(() -> registrations(f, false, 0), () -> households(f, false, 0));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("registrations", r.get(0));
        out.put("households", r.get(1));
        return out;
    }

    @Override
    public final Map<String, Object> weeklyChart(Filters f) {
        List<Map<String, Object>> weekly = weekly(f);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("weekly", weekly);
        out.put("svg", Fmt.weeklySvg(weekly));
        return out;
    }

    @Override
    public final Map<String, Object> beneficiaryListView(Filters f, int page) {
        return beneficiaryListView(f, page, Limits.BENEFICIARIES);
    }

    @Override
    public final Map<String, Object> beneficiaryListView(Filters f, int page, int size) {
        Map<String, Object> data = beneficiaryList(f.q, page, size, f);
        Map<String, Object> out = new LinkedHashMap<>(data);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (data.get("rows") instanceof List<?> list) {
            for (Object o : list) {
                @SuppressWarnings("unchecked")
                Map<String, Object> raw = (Map<String, Object>) o;
                Map<String, Object> row = commonColumns(raw);
                addDiseaseColumns(raw, row);
                row.put("status", Num.truthy(raw.get("status")) ? raw.get("status") : notScreenedLabel());
                rows.add(row);
            }
        }
        out.put("rows", rows);
        return out;
    }

    // ------------------------------------------------------------------ hooks for subclasses

    /** Adds disease-specific list columns (for example TB adds CXR and TrueNat). Default: none. */
    protected void addDiseaseColumns(Map<String, Object> raw, Map<String, Object> row) {
    }

    /** Status shown when a beneficiary has no screening for this disease. */
    protected String notScreenedLabel() {
        return "Not screened";
    }

    // ------------------------------------------------------------------ shared helpers

    private static Map<String, Object> commonColumns(Map<String, Object> b) {
        // Arrays.asList, not List.of: a missing first or last name is null and is skipped, not an error
        String full = String.join(" ", java.util.Arrays.asList(b.get("FirstName"), b.get("LastName")).stream()
                .filter(Num::truthy).map(String::valueOf).toList());
        String masked = Fmt.maskName(full);
        Map<String, Object> r = new LinkedHashMap<>();
        // as text: a person id (e.g. 105100000000031582) is past 2^53, so a JSON number loses digits in JavaScript
        r.put("id", Num.truthy(b.get("id")) ? String.valueOf(b.get("id")) : null);
        r.put("name", Num.truthy(masked) ? masked : "—");
        r.put("ageSex", Num.truthy(b.get("ageSex")) ? b.get("ageSex") : Num.truthy(b.get("Gender")) ? b.get("Gender") : "—");
        return r;
    }

    /** Value or an em dash, for table cells. */
    protected static Object orDash(Object v) {
        return Num.truthy(v) ? v : "—";
    }
}
