package com.iemr.tbmja.controller;

import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.iemr.tbmja.dto.Filters;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Geography endpoints shared by every disease: filter suggestions and level counts. */
@RestController
public class GeoFilterController extends BaseApiController {

    private final GeoService geo;
    private final com.iemr.tbmja.service.CoverageService coverage;
    private final com.iemr.tbmja.service.CampService camps;

    public GeoFilterController(PageSupport pages, GeoService geo, com.iemr.tbmja.service.CoverageService coverage,
                               com.iemr.tbmja.service.CampService camps) {
        super(pages);
        this.geo = geo;
        this.coverage = coverage;
        this.camps = camps;
    }

    /**
     * The filter bar: the applied picks, their names, the breadcrumb and the dropdown lists.
     */
    @GetMapping("/api/filters")
    public ResponseEntity<Object> filterBar(HttpServletRequest req) {
        return respond(req, () -> {
            Filters F = filters(req);
            Map<String, List<Map<String, Object>>> opts = new LinkedHashMap<>(geo.filterOptions(F));
            opts.remove("blocks");
            opts.remove("phis");
            Map<String, Object> applied = new LinkedHashMap<>();
            applied.put("state", F.state);
            applied.put("district", F.district);
            applied.put("tu", F.tu);
            applied.put("facility", F.facility);
            applied.put("village", F.village);
            applied.put("team", F.team);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("applied", applied);
            body.put("names", GeoService.filterNames(F, opts));
            Map<String, String> names = GeoService.filterNames(F, opts);
            body.put("period", com.iemr.tbmja.service.CampService.period(F));
            body.put("dataAsOf", camps.dataAsOf(F));
            body.put("breadcrumb", PageSupport.crumbs(F, "/", names));
            body.put("options", opts);
            return body;
        });
    }

    @GetMapping("/api/filters/suggest")
    public ResponseEntity<Object> suggest(HttpServletRequest req) {
        return respond(req, () -> Map.of("options",
                geo.suggestFilterOptions(filters(req), param(req, "level"), param(req, "q"))));
    }

    /**
     * States, districts, TUs, PHIs, villages and camp teams in the drill-down,
     * each split into active (a CONDUCTED or ONGOING camp overlapping the dates) and inactive.
     */
    @GetMapping("/api/dashboard/geo")
    public ResponseEntity<Object> geoKpis(HttpServletRequest req) {
        return respond(req, () -> com.iemr.tbmja.web.Explanation.attach(coverage.coverage(filters(req)),
                com.iemr.tbmja.service.GeoExplanations.geo()));
    }

    /**
     * The rows behind one card number: level=state|district|tu|facility|village|team (or the
     * summary keys blocks, phis, villages, campTeams), status=total|active|inactive, q, and paging:
     * pageSize (1-500, default 50), page (1-based, first 10,000 rows) or after (nextCursor of the
     * previous page, any depth), sort=name|id.
     * Same filters as /api/dashboard/geo, so {@code count} equals the card.
     */
    @GetMapping("/api/dashboard/geo/list")
    public ResponseEntity<Object> geoList(HttpServletRequest req) {
        String format = com.iemr.tbmja.web.Export.format(param(req, "format"));
        if (format != null) {
            // DB-10 export: the list's rows (not just one page; the first 50,000 of a longer list), same filters, as CSV or Excel.
            return respond(req, () -> {
                Map<String, Object> all = coverage.listAll(filters(req), param(req, "level"), param(req, "status"), param(req, "q"));
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> rows = (List<Map<String, Object>>) all.get("rows");
                return com.iemr.tbmja.web.Export.file(format, all.get("level") + "-" + all.get("status"),
                        com.iemr.tbmja.service.CoverageService.exportColumns(param(req, "level")), rows,
                        com.iemr.tbmja.support.Num.l(all.get("total")), !Boolean.FALSE.equals(all.get("totalExact")));
            });
        }
        return respond(req, () -> coverage.list(filters(req), param(req, "level"), param(req, "status"),
                param(req, "q"), com.iemr.tbmja.service.CoverageService.Paging.of(
                        param(req, "pageSize"), param(req, "page"), param(req, "after"), param(req, "sort"))));
    }
}
