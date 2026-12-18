package com.iemr.tbmja.controller;

import com.iemr.tbmja.disease.DiseaseProgram;
import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.support.Pager;
import com.iemr.tbmja.web.Explanation;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dashboard tiles for any disease programme.
 *
 * <p>Each endpoint answers at {@code /api/{disease}/dashboard/...} (for example
 * {@code /api/tb/dashboard/outcomes}) and at the older {@code /api/dashboard/...}, which uses the
 * default programme (TB).</p>
 */
@RestController
public class DiseaseDashboardController extends BaseApiController {

    private final DiseaseRegistry diseases;

    public DiseaseDashboardController(PageSupport pages, DiseaseRegistry diseases) {
        super(pages);
        this.diseases = diseases;
    }

    private DiseaseProgram program(String code) {
        return diseases.get(code);
    }

    /** The response with the programme's {@code explanation} for this view added, when it has one. */
    private Object explained(String disease, String view, Object response) {
        return Explanation.attach(response, program(disease).explanation(view));
    }

    @GetMapping("/api/diseases")
    public ResponseEntity<Object> list(HttpServletRequest req) {
        return respond(req, () -> Map.of("diseases", diseases.list()));
    }

    /** Village camp summary (BRD DB-11..18): needs village=<Nikshay village id>. */
    @GetMapping({"/api/dashboard/village-summary", "/api/{disease}/dashboard/village-summary"})
    public ResponseEntity<Object> villageSummary(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "village-summary", program(disease).villageSummary(filters(req))));
    }

    /** TB cascade indicators (1.0 ... 5.0) with value and logic, for the scope, area and dates. */
    @GetMapping({"/api/dashboard/indicators", "/api/{disease}/dashboard/indicators"})
    public ResponseEntity<Object> indicators(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "indicators", program(disease).indicators(filters(req))));
    }

    @GetMapping({"/api/dashboard/outcomes", "/api/{disease}/dashboard/outcomes"})
    public ResponseEntity<Object> outcomes(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "outcomes", program(disease).outcomes(filters(req))));
    }

    @GetMapping({"/api/dashboard/registrations", "/api/{disease}/dashboard/registrations"})
    public ResponseEntity<Object> registrations(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "registrations", program(disease).registrations(filters(req), "1".equals(req.getParameter("detail")), detailPage(req))));
    }

    @GetMapping({"/api/dashboard/households", "/api/{disease}/dashboard/households"})
    public ResponseEntity<Object> households(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "households", program(disease).households(filters(req), "1".equals(req.getParameter("detail")), detailPage(req))));
    }

    /**
     * The 0-based page of a detail=1 sheet ({@link com.iemr.tbmja.support.Limits#SHEET} rows a page); 400 page-too-deep
     * past {@link BeneficiaryController#MAX_LIST_OFFSET} rows, as the beneficiary list.
     */
    static int detailPage(HttpServletRequest req) {
        int page = page(req);
        if ((long) Math.max(0, page) * com.iemr.tbmja.support.Limits.SHEET > BeneficiaryController.MAX_LIST_OFFSET) {
            throw new PageSupport.ApiError(400, "page-too-deep");
        }
        return page;
    }

    @GetMapping({"/api/dashboard/coverage", "/api/{disease}/dashboard/coverage"})
    public ResponseEntity<Object> coverage(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "coverage", program(disease).coverageOverview(filters(req))));
    }

    @GetMapping({"/api/dashboard/weekly", "/api/{disease}/dashboard/weekly"})
    public ResponseEntity<Object> weekly(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "weekly", program(disease).weeklyChart(filters(req))));
    }

    @GetMapping({"/api/dashboard/analysis", "/api/{disease}/dashboard/analysis"})
    public ResponseEntity<Object> analysis(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "analysis", program(disease).analysis(filters(req))));
    }

    @GetMapping({"/api/dashboard/matrix", "/api/{disease}/dashboard/matrix"})
    public ResponseEntity<Object> matrix(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "matrix", Map.of("matrix", program(disease).matrix(filters(req)))));
    }

    /**
     * Screening, coverage and TB yield per area one level below the selection; level= picks another level.
     * JSON is paged (page 1-based, pageSize 1-500, default the first 50 areas, sorted by people screened): rows holds
     * the page, paging its position, totals stays the sum of every area. The file export holds every area.
     */
    @GetMapping({"/api/dashboard/breakdown", "/api/{disease}/dashboard/breakdown"})
    public ResponseEntity<Object> breakdown(HttpServletRequest req, @PathVariable(required = false) String disease) {
        // format=csv / xlsx: the same rows as a file (as the beneficiaries export); no format: JSON, one page.
        // Inside respond, so a bad format or page is a 400.
        return respond(req, () -> {
            String format = com.iemr.tbmja.web.Export.format(param(req, "format"));
            Pager pager = format == null ? Pager.of(param(req, "page"), param(req, "pageSize")) : null;
            Map<String, Object> body = withMopUp(program(disease).breakdown(filters(req), param(req, "level")), mopUpThreshold);
            return format == null ? explained(disease, "breakdown", paged(body, pager)) : exportBreakdown(format, body);
        });
    }

    /** The breakdown with only {@code pager}'s rows and a paging block; everything else unchanged. */
    static Map<String, Object> paged(Map<String, Object> body, Pager pager) {
        if (body == null) return null;
        List<?> rows = body.get("rows") instanceof List<?> l ? l : List.of();
        Map<String, Object> out = new LinkedHashMap<>(body);
        out.put("rows", pager.slice(rows));
        out.put("paging", pager.meta(rows.size()));
        return out;
    }

    /** Most rows one breakdown export holds, as the other exports: a longer breakdown is cut to its first rows. */
    static final int EXPORT_MAX = com.iemr.tbmja.web.Export.MAX_ROWS;

    /** Column header of the area id and name per breakdown level. */
    static final Map<String, String> LEVEL_LABELS = Map.of(
            "state", "State", "district", "District", "tu", "Block/TU", "facility", "PHI", "village", "Village");

    /** The breakdown rows (with mopUpRequired) as CSV / Excel, file named after the level: village-breakdown.csv. */
    @SuppressWarnings("unchecked")
    static ResponseEntity<Object> exportBreakdown(String format, Map<String, Object> body) {
        List<Map<String, Object>> rows = body != null && body.get("rows") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        long total = rows.size();
        rows = com.iemr.tbmja.web.Export.firstRows(rows);   // a longer list: its first EXPORT_MAX rows, in the breakdown's order
        String level = body == null || body.get("level") == null ? "area" : String.valueOf(body.get("level"));
        String label = LEVEL_LABELS.getOrDefault(level, "Area");
        List<com.iemr.tbmja.web.Export.Column> cols = List.of(
                new com.iemr.tbmja.web.Export.Column(label + " ID", "id"),
                new com.iemr.tbmja.web.Export.Column(label, "name"),
                new com.iemr.tbmja.web.Export.Column("People registered", "enumerated"),
                new com.iemr.tbmja.web.Export.Column("People screened", "screened"),
                new com.iemr.tbmja.web.Export.Column("Coverage %", "coverage"),
                new com.iemr.tbmja.web.Export.Column("Mop-up required", "mopUpRequired"),
                new com.iemr.tbmja.web.Export.Column("Presumptive TB", "presumptive"),
                new com.iemr.tbmja.web.Export.Column("CXR done", "cxrDone"),
                new com.iemr.tbmja.web.Export.Column("Abnormal CXR", "abnormalCxr"),
                new com.iemr.tbmja.web.Export.Column("Sputum collected", "sputum"),
                new com.iemr.tbmja.web.Export.Column("NAAT tested", "naatTested"),
                new com.iemr.tbmja.web.Export.Column("TB detected", "detected"),
                new com.iemr.tbmja.web.Export.Column("Started treatment", "treated"),
                new com.iemr.tbmja.web.Export.Column("Yield per lakh", "yieldPerLakh"));
        return com.iemr.tbmja.web.Export.file(format, level + "-breakdown", cols, rows, total);
    }

    /** Coverage % below which an area needs a mop-up camp (the same setting as the camps' mop-up count). */
    @Value("${app.camps.mop-up-threshold:85}")
    int mopUpThreshold = 85;

    /**
     * The breakdown with mopUpThreshold, and on each row mopUpRequired: true when its coverage is below the
     * threshold, false at or above it, null when coverage is unknown (nobody enumerated). Nothing else changes.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> withMopUp(Map<String, Object> body, int threshold) {
        if (body == null) return null;
        Map<String, Object> out = new LinkedHashMap<>(body);
        if (body.get("rows") instanceof List<?> rows) {
            List<Map<String, Object>> marked = new ArrayList<>();
            for (Object o : rows) {
                Map<String, Object> r = new LinkedHashMap<>((Map<String, Object>) o);
                Object cov = r.get("coverage");
                r.put("mopUpRequired", cov instanceof Number n ? n.doubleValue() < threshold : null);
                marked.add(r);
            }
            out.put("rows", marked);
        }
        out.put("mopUpThreshold", threshold);
        return out;
    }

    /**
     * Follow-up lists (people stuck at a step: presumptive without sputum or X-ray, sputum without a NAAT result,
     * RR/MDR-TB not on treatment) with counts; each list opens at /api/{disease}/beneficiaries?outcome=<key>.
     */
    @GetMapping({"/api/dashboard/followup", "/api/{disease}/dashboard/followup"})
    public ResponseEntity<Object> followUp(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> {
            // byDistrict and teamBacklog are paged on their own (1-based, pageSize 1-500, default the first 50);
            // the list counts still cover everyone
            Pager districts = Pager.of(param(req, "districtPage"), param(req, "districtPageSize"));
            Pager teams = Pager.of(param(req, "teamPage"), param(req, "teamPageSize"));
            return explained(disease, "followup", pagedFollowUp(program(disease).followUp(filters(req)), districts, teams));
        });
    }

    /** The follow-up body with byDistrict and teamBacklog cut to their pages, plus byDistrictPaging / teamBacklogPaging. */
    static Map<String, Object> pagedFollowUp(Map<String, Object> body, Pager districts, Pager teams) {
        return teams.page(districts.page(body, "byDistrict", "byDistrictPaging"), "teamBacklog", "teamBacklogPaging");
    }

    @GetMapping({"/api/dashboard/unscreened", "/api/{disease}/dashboard/unscreened"})
    public ResponseEntity<Object> unscreened(HttpServletRequest req, @PathVariable(required = false) String disease) {
        return respond(req, () -> explained(disease, "unscreened", program(disease).unscreened(filters(req))));
    }
}
