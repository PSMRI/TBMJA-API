package com.iemr.tbmja.disease;

import com.iemr.tbmja.dto.Filters;

import java.util.List;
import java.util.Map;

/**
 * Contract every disease programme (TB, and later others) implements.
 *
 * <p>Controllers never talk to a disease's SQL directly. They ask {@link DiseaseRegistry} for the
 * programme by its code (the {@code {disease}} path segment) and call these methods. To add a new
 * disease, extend {@link AbstractDiseaseProgram}, implement the abstract data methods, and annotate
 * the class with {@code @Component}. No controller changes are needed.</p>
 *
 * <p>All results are JSON-ready maps and lists, so each disease can return its own fields.</p>
 */
public interface DiseaseProgram {

    // ------------------------------------------------------------------ identity

    /** URL code, lower case, for example {@code tb}. */
    String code();

    /** Human name, for example "Tuberculosis". */
    String displayName();

    /** Code, name and anything else the UI needs to label this programme. */
    Map<String, Object> info();

    // ------------------------------------------------------------------ dashboard tiles

    /** Registered / screened / pending counts for the filtered population. */
    Map<String, Object> coverage(Filters f);

    /** Screening funnel and test outcomes (disease specific keys). */
    Map<String, Object> outcomes(Filters f);

    /** Village camp summary (BRD DB-11..18); 404 not-available when a programme has none yet. */
    default Map<String, Object> villageSummary(Filters f) {
        throw new com.iemr.tbmja.web.PageSupport.ApiError(404, "not-available");
    }

    /** Screening and TB yield per area one level below the selection (or {@code level}); 404 when a programme has none. */
    default Map<String, Object> breakdown(Filters f, String level) {
        throw new com.iemr.tbmja.web.PageSupport.ApiError(404, "not-available");
    }

    /** Camp villages with coverage below {@code threshold} percent; null when the programme cannot tell. */
    default Long mopUpVillages(Filters f, java.util.Set<Integer> villages, int threshold) {
        return null;
    }

    /** {@link #mopUpVillages} as a list of villages; null when the programme cannot tell. */
    default List<Map<String, Object>> mopUpVillageList(Filters f, java.util.Set<Integer> villages, int threshold) {
        return null;
    }

    /** Programme indicators with their logic; 404 not-available when a programme has none yet. */
    default Map<String, Object> indicators(Filters f) {
        throw new com.iemr.tbmja.web.PageSupport.ApiError(404, "not-available");
    }

    /** Pie charts and insight cards for the analysis tab. */
    Map<String, Object> analysis(Filters f);

    /** Registrations by geography; {@code detail} adds a paged row list. */
    Map<String, Object> registrations(Filters f, boolean detail, int page);

    /** Households by geography; {@code detail} adds a paged row list. */
    Map<String, Object> households(Filters f, boolean detail, int page);

    /** Screened per week, oldest first. */
    List<Map<String, Object>> weekly(Filters f);

    /** Indicator matrix rows. */
    List<Map<String, Object>> matrix(Filters f);

    /** People registered but not yet screened. */
    Map<String, Object> unscreened(Filters f);

    /** Follow-up lists (people stuck at a step) with their counts; each opens the beneficiary list by its outcome. */
    default Map<String, Object> followUp(Filters f) {
        throw new com.iemr.tbmja.web.PageSupport.ApiError(404, "not-available");
    }

    /**
     * The {@code explanation} object for a dashboard response (how its values are calculated), or null when
     * the programme has none. {@code view} is the endpoint name: outcomes, indicators, matrix, unscreened,
     * weekly, analysis, registrations, households, coverage, village-summary.
     */
    default Map<String, Object> explanation(String view) {
        return null;
    }

    // ------------------------------------------------------------------ beneficiaries

    /** Raw beneficiary page: {@code rows} plus paging meta. Rows are unmasked. */
    Map<String, Object> beneficiaryList(String q, int page, int size, Filters f);

    /** Beneficiary KPI strip. */
    Map<String, Object> beneficiarySummary(Filters f);

    /** Full profile card, or {@code null} when the id is unknown. */
    Map<String, Object> beneficiaryProfile(String id);

    // ------------------------------------------------------------------ composed views (implemented once in the base class)

    /** Registrations and households side by side. */
    Map<String, Object> coverageOverview(Filters f);

    /** Weekly series plus its rendered SVG. */
    Map<String, Object> weeklyChart(Filters f);

    /** Beneficiary page with names masked and display columns filled in. */
    Map<String, Object> beneficiaryListView(Filters f, int page);

    /** Same as {@link #beneficiaryListView(Filters, int)} with a page size (exports read big pages). */
    Map<String, Object> beneficiaryListView(Filters f, int page, int size);
}
