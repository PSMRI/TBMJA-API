package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.disease.AbstractDiseaseProgram;
import com.iemr.tbmja.dto.Filters;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Tuberculosis programme (TB Mukt Janjati Abhiyaan). Reached at {@code /api/tb/...} and, as the
 * default programme, at the older {@code /api/dashboard/...} URLs.
 *
 * <p>The TB SQL lives in {@link TbScreeningService}. This class adapts it to the common
 * {@link com.iemr.tbmja.disease.DiseaseProgram} contract and adds the TB list columns.</p>
 */
@Component
public class TbDiseaseProgram extends AbstractDiseaseProgram {

    public static final String CODE = "tb";

    private final TbScreeningService tb;
    private final TbIndicatorService indicators;
    private final TbVillageSummaryService village;

    public TbDiseaseProgram(TbScreeningService tb, TbIndicatorService indicators, TbVillageSummaryService village) {
        super(CODE, "Tuberculosis");
        this.tb = tb;
        this.indicators = indicators;
        this.village = village;
    }

    /** Village camp summary, BRD DB-11..18. */
    @Override
    public Map<String, Object> villageSummary(Filters f) {
        return village.summary(f);
    }

    /** The TB cascade from "Logic and Formulas.xlsx". */
    @Override
    public Map<String, Object> indicators(Filters f) {
        return indicators.indicators(f);
    }

    @Override
    public Map<String, Object> breakdown(Filters f, String level) {
        return indicators.breakdown(f, level);
    }

    @Override
    public Long mopUpVillages(Filters f, java.util.Set<Integer> villages, int threshold) {
        return indicators.mopUpVillages(f, villages, threshold);
    }

    @Override
    public java.util.List<Map<String, Object>> mopUpVillageList(Filters f, java.util.Set<Integer> villages, int threshold) {
        return indicators.mopUpVillageList(f, villages, threshold);
    }

    @Override
    public Map<String, Object> coverage(Filters f) {
        return tb.coverageCounts(f);
    }

    @Override
    public Map<String, Object> outcomes(Filters f) {
        return tb.screeningOutcomes(f);
    }

    @Override
    public Map<String, Object> analysis(Filters f) {
        return tb.dashboardAnalysis(f);
    }

    @Override
    public Map<String, Object> registrations(Filters f, boolean detail, int page) {
        return tb.registrationBreakdown(f, detail, page);
    }

    @Override
    public Map<String, Object> households(Filters f, boolean detail, int page) {
        return tb.householdBreakdown(f, detail, page);
    }

    @Override
    public List<Map<String, Object>> weekly(Filters f) {
        return tb.weeklyScreened(f);
    }

    @Override
    public List<Map<String, Object>> matrix(Filters f) {
        return tb.matrixCounts(f);
    }

    @Override
    public Map<String, Object> unscreened(Filters f) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(tb.unscreenedPopulation(f));
        out.putAll(TbScreeningService.unscreenedReasons());
        return out;
    }

    @Override
    public Map<String, Object> followUp(Filters f) {
        return indicators.gapCounts(f);
    }

    @Override
    public Map<String, Object> explanation(String view) {
        return switch (view) {
            case "outcomes" -> TbExplanations.outcomes();
            case "indicators" -> TbExplanations.indicators();
            case "matrix" -> TbExplanations.matrix();
            case "unscreened" -> TbExplanations.unscreened();
            case "weekly" -> TbExplanations.weekly();
            case "analysis" -> TbExplanations.analysis();
            case "registrations" -> TbExplanations.registrations();
            case "households" -> TbExplanations.households();
            case "coverage" -> TbExplanations.coverage();
            case "village-summary" -> TbExplanations.villageSummary();
            case "breakdown" -> TbExplanations.breakdown();
            case "followup" -> TbExplanations.followup();
            default -> null;
        };
    }

    @Override
    public Map<String, Object> beneficiaryList(String q, int page, int size, Filters f) {
        return tb.beneficiaryList(q, page, size, f);
    }

    @Override
    public Map<String, Object> beneficiarySummary(Filters f) {
        return tb.beneficiarySummary(f);
    }

    @Override
    public Map<String, Object> beneficiaryProfile(String id) {
        return tb.beneficiaryProfile(id);
    }

    /**
     * TB list columns (BRD DB-24): age, sex, village, screening date, chest X-ray and TrueNat
     * results; "status" (current TB case status) is added by the base class. Name stays masked.
     */
    @Override
    protected void addDiseaseColumns(Map<String, Object> raw, Map<String, Object> row) {
        row.put("age", ageYears(raw.get("DOB"), raw.get("RegDate")));
        row.put("sex", orDash(raw.get("Gender")));
        row.put("village", orDash(raw.get("village")));
        row.put("villageId", raw.get("villageId"));
        row.put("screeningDate", raw.get("screeningDate"));
        row.put("cxr", orDash(raw.get("cxr")));
        row.put("tn", orDash(raw.get("tn")));
        // TB unit of the address village and the camp team (van) that registered the person, when known
        row.put("tuId", raw.get("tuId"));
        row.put("tbUnit", raw.get("tbUnit"));
        row.put("blockTeamId", raw.get("blockTeamId"));
        row.put("blockTeam", raw.get("blockTeam"));
    }

    /** Age in whole years on the registration date (as every dashboard age); on today when it is missing. */
    static Integer ageYears(Object dob, Object regDate) {
        if (dob == null) return null;
        try {
            java.time.LocalDate d = day(dob);
            java.time.LocalDate on = regDate == null ? null : day(regDate);
            int years = java.time.Period.between(d, on != null ? on : java.time.LocalDate.now(com.iemr.tbmja.support.Fmt.IST)).getYears();
            // a birth date after the registration date: 0, as the profile age and the "<1 yrs" list label
            return Math.max(0, years);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static java.time.LocalDate day(Object v) {
        String s = String.valueOf(v);
        return java.time.LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
    }
}
