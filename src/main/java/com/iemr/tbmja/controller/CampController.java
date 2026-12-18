package com.iemr.tbmja.controller;

import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.CampService;
import org.springframework.beans.factory.annotation.Value;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Camps as AMRIT records them (a van's visits in a village, from i_ben_flow_outreach). Read only:
 * AMRIT has no camp plans, so there is nothing to create here.
 */
@RestController
public class CampController extends BaseApiController {

    private final CampService camps;
    private final DiseaseRegistry diseases;
    private final int mopUpThreshold;

    public CampController(PageSupport pages, CampService camps, DiseaseRegistry diseases,
                          @Value("${app.camps.mop-up-threshold:85}") int mopUpThreshold) {
        super(pages);
        this.camps = camps;
        this.diseases = diseases;
        this.mopUpThreshold = mopUpThreshold;
    }

    /**
     * Camps in the user's area with status, counts and last sync to central. Same filters as the
     * dashboard: state..village, team, from, to (default last 30 days, dates=all for no limit), campStatus.
     */
    @GetMapping("/api/camps")
    public ResponseEntity<Object> list(HttpServletRequest req) {
        return respond(req, () -> {
            Filters F = filters(req);
            // camps is paged: page 1-based, pageSize 1-500, default the first 50 (summary counts every camp)
            com.iemr.tbmja.support.Pager pager = com.iemr.tbmja.support.Pager.of(param(req, "page"), param(req, "pageSize"));
            // mopUpVillages is paged on its own: mopUpPage 1-based, mopUpPageSize 1-500, default the first 50
            // (summary.mopUp still counts every village)
            com.iemr.tbmja.support.Pager mopUpPager = com.iemr.tbmja.support.Pager.of(param(req, "mopUpPage"), param(req, "mopUpPageSize"));
            // mop-up: camp villages whose coverage (default programme) is below app.camps.mop-up-threshold.
            // Coverage ignores the camp-status limit (the list is status-independent), keeping area, team and dates.
            Filters coverageF = mopUpFilters(F);
            return com.iemr.tbmja.web.Explanation.attach(
                    mopUpPager.page(camps.campList(F, (villages, t) -> diseases.get(null).mopUpVillages(coverageF, villages, t),
                            (villages, t) -> diseases.get(null).mopUpVillageList(coverageF, villages, t), mopUpThreshold, pager),
                            "mopUpVillages", "mopUpPaging"),
                    com.iemr.tbmja.service.GeoExplanations.camps());
        });
    }

    /**
     * The filters the mop-up coverage is read with: a copy of {@code F} without campStatus and its camp windows,
     * so a finished village is not left out of its own coverage when the list is limited to ongoing camps.
     * Area, team, dates and the user's scope stay.
     */
    public static Filters mopUpFilters(Filters F) {
        Filters f = F.copy();
        f.campStatus = "";
        f.campWindows = null;
        return f;
    }
}
