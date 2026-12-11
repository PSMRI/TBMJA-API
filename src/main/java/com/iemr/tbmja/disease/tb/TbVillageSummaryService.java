package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.dto.Camp;
import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport.ApiError;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Village camp summary (BRD FR-1 6.4, DB-11..DB-18) for one village (Nikshay village id), from
 * AMRIT data only:
 * <ul>
 *   <li>Camp status, actual start / end dates and actual days: the van visits in
 *       db_iemr.i_ben_flow_outreach for the village ({@link CampService}).</li>
 *   <li>Households: db_identity.i_householddetails rows with villageid = the village.</li>
 *   <li>Enumerated population: people registered with that permanent address village
 *       (i_beneficiaryaddress.PermVillageId), any date.</li>
 *   <li>Screened: indicator 1.0 of "Logic and Formulas.xlsx" in the period; unscreened = enumerated
 *       minus screened, with its breakdown (DB-18 / DB-23).</li>
 * </ul>
 * The planned figures (reason not conducted, estimated population, estimated camp days) come from
 * microplanning (FR-4), which AMRIT does not have: they are null and listed in {@code notAvailable}.
 */
@Service
public class TbVillageSummaryService {

    private final NativeQueryRepository db;
    private final CampService camps;
    private final TbScreeningService tb;

    public TbVillageSummaryService(NativeQueryRepository db, CampService camps, TbScreeningService tb) {
        this.db = db;
        this.camps = camps;
        this.tb = tb;
    }

    public Map<String, Object> summary(Filters F) {
        Long villageId = Num.posId(F.village);
        if (villageId == null) throw new ApiError(400, "village-required");
        String I = db.iemrDb();
        String D = db.identityDb();
        Map<String, Object> idParam = Map.of("village", villageId);

        List<Map<String, Object>> place = NativeQueryRepository.checked("village.place", () -> db.iemr(
                "SELECT v.NikshayVillageID villageId, v.VillageName villageName, f.NikshayFacilityID facilityId, f.FacilityName facilityName,\n"
                        + "       t.NikshayTUID tuId, t.TUName tuName, d.NikshayDistrictID districtId, d.DistrictName districtName,\n"
                        + "       n.NikshayStateID stateId, n.StateName stateName\n"
                        + "FROM " + I + ".m_nikshay_village v\n"
                        + "JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID\n"
                        + "JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID\n"
                        + "JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID\n"
                        + "JOIN " + I + ".m_nikshay_state n ON n.NikshayStateID = d.NikshayStateID\n"
                        + "WHERE v.NikshayVillageID = :village", idParam));
        if (place.isEmpty()) throw new ApiError(404, "not-found");

        // ---- camp (DB-15, DB-16 actual days, status)
        List<CampService.CampView> views = camps.campViews(F);
        LocalDate start = null;
        LocalDate end = null;
        boolean ongoing = false;
        long people = 0;
        Set<Integer> teams = new LinkedHashSet<>();
        for (CampService.CampView v : views) {
            Camp c = v.camp();
            if (start == null || c.getStartDate().isBefore(start)) start = c.getStartDate();
            if (end == null || c.getEndDate().isAfter(end)) end = c.getEndDate();
            if (v.status() == CampStatus.ONGOING) ongoing = true;
            people += c.getPeople();
            teams.add(c.getVanId());
        }
        LocalDate lastEver = null;
        for (Camp c : camps.campsInArea(F)) {
            if (lastEver == null || c.getEndDate().isAfter(lastEver)) lastEver = c.getEndDate();
        }
        Map<String, Object> camp = new LinkedHashMap<>();
        String status = views.isEmpty() ? "NO_CAMP" : ongoing ? CampStatus.ONGOING.name() : CampStatus.CONDUCTED.name();
        camp.put("status", status);
        camp.put("statusLabel", views.isEmpty() ? "No camp in period" : ongoing ? CampStatus.ONGOING.label : CampStatus.CONDUCTED.label);
        camp.put("startDate", start == null ? null : start.toString());
        camp.put("endDate", ongoing || end == null ? null : end.toString());   // DB-15: blank while ongoing
        camp.put("lastVisitDate", end == null ? null : end.toString());
        camp.put("actualDays", views.isEmpty() ? 0 : camps.distinctCampDays(F));   // DB-16: distinct visit days
        camp.put("estimatedDays", null);                                        // DB-16: microplanning
        camp.put("reasonNotConducted", null);                                   // DB-11: microplanning
        camp.put("peopleSeen", people);
        camp.put("teams", teamNames(teams, I));
        camp.put("lastCampDate", lastEver == null ? null : lastEver.toString());

        // ---- households (DB-12) and population (DB-13, DB-14, DB-17, DB-18)
        Map<String, Object> hh = first(NativeQueryRepository.checked("village.households", () -> db.identity(
                "SELECT COUNT(*) n FROM " + tb.householdTable() + " h\n"
                        + "WHERE h.villageid = :village AND (h.Deleted = 0 OR h.Deleted IS NULL)", idParam)));
        Map<String, Object> un = tb.unscreenedPopulation(F);
        Map<String, Object> population = new LinkedHashMap<>();
        population.put("estimated", null);
        population.put("enumerated", Num.l(un.get("enumerated")));
        population.put("screened", Num.l(un.get("reached")));
        population.put("unscreened", Num.l(un.get("total")));

        Map<String, Object> unscreened = new LinkedHashMap<>();
        unscreened.put("total", Num.l(un.get("total")));
        unscreened.put("male", Num.l(un.get("male")));
        unscreened.put("female", Num.l(un.get("female")));
        unscreened.put("transgender", Num.l(un.get("trans")));
        unscreened.put("sexNotRecorded", Num.l(un.get("unknown")));
        unscreened.put("pregnantWomen", Num.l(un.get("pregnant")));
        unscreened.put("children15OrBelow", Num.l(un.get("children15")));
        unscreened.putAll(TbScreeningService.unscreenedReasons());

        List<Map<String, Object>> notAvailable = new ArrayList<>();
        notAvailable.add(gap("DB-11", "camp.reasonNotConducted", "Reason camp not conducted: needs camp plans (FR-4 microplanning); AMRIT has none"));
        notAvailable.add(gap("DB-13", "population.estimated", "Estimated village population: microplanning (FR-4)"));
        notAvailable.add(gap("DB-16", "camp.estimatedDays", "Estimated camp days: microplanning (FR-4); actualDays is shown"));
        notAvailable.add(gap("DB-23", "unscreenedBreakdown.reasons", "Reasons for not screening are not recorded in AMRIT"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("village", place.get(0));
        body.put("period", CampService.period(F));
        body.put("camp", camp);
        body.put("households", Num.l(get(hh, "n")));
        body.put("population", population);
        body.put("screenedBreakdown", tb.matrixCounts(F));
        body.put("unscreenedBreakdown", unscreened);
        body.put("dataAsOf", camps.dataAsOf(F));
        body.put("notAvailable", notAvailable);
        return body;
    }

    private List<Map<String, Object>> teamNames(Set<Integer> vans, String I) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (vans.isEmpty()) return out;
        Map<String, Object> params = new LinkedHashMap<>();
        List<String> ph = new ArrayList<>();
        int i = 0;
        for (Integer v : vans) {
            params.put("v" + i, v);
            ph.add(":v" + i++);
        }
        for (Map<String, Object> r : NativeQueryRepository.checked("village.teams", () -> db.iemr(
                "SELECT VanID id, IFNULL(NULLIF(TRIM(VanName),''), CONCAT('Van ', VanID)) name FROM " + I + ".m_van\n"
                        + "WHERE VanID IN (" + String.join(",", ph) + ")", params))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", Num.i(r.get("id")));
            m.put("name", r.get("name"));
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> gap(String id, String field, String why) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requirement", id);
        m.put("field", field);
        m.put("reason", why);
        return m;
    }

    private static Map<String, Object> first(List<Map<String, Object>> rows) {
        return rows == null || rows.isEmpty() ? Map.of() : rows.get(0);
    }

    private static Object get(Map<String, Object> m, String k) {
        return m == null ? null : m.get(k);
    }
}
