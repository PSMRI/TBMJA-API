package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.support.IdentityKeys;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.dto.SqlPart;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Num;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The TB cascade indicators from "Logic and Formulas.xlsx" (screening -> diagnosis -> treatment
 * -> DR-TB), counted per person over the AMRIT STOP-TB tables (columns as mapped by FLW-API):
 * <ul>
 *   <li>{@code sr} = db_iemr.tb_screening (ben_reg_id, visit_date, sympotomatic, asymptomatic, history_check, deleted)</li>
 *   <li>{@code sp} = db_iemr.tb_suspected (benRegID, chest_xray_result, sputum_test_result, mdr_rif_result, is_drtb_confirmed)</li>
 *   <li>{@code cs} = db_iemr.tb_confirmed_cases (benRegID, treatment_start_date)</li>
 * </ul>
 * <p>People = those with a TB screening row in the period (sr.visit_date) whose permanent address
 * village (i_beneficiaryaddress.PermVillageId, a Nikshay village id) is inside the selected area.
 * A person has several suspected / treatment rows over follow-ups, so each flag is "any row of the
 * person": per-row conditions of the sheet that use one table only (e.g. 4.0) stay on one row.</p>
 */
@Service
public class TbIndicatorService {

    /** One indicator of the sheet: code, name, logic as written in the sheet, SQL sum (null = no logic yet). */
    public record Indicator(String code, String name, String logic, String sql) { }

    public static final List<Indicator> INDICATORS = List.of(
            new Indicator("1.0", "Number of people screened for TB",
                    "sr.sympotomatic = 'Yes' OR sr.asymptomatic = 'Yes'", "p.sym OR p.asym"),
            new Indicator("1.1", "Number of people screened with CXR",
                    "sp.chest_xray_result IS NOT NULL", "s.cxr"),
            new Indicator("1.2", "Number of people with presumptive TB",
                    "sr.sympotomatic = 'Yes' OR chest_xray_result IN ('TB Presumptive','Positive')", "p.sym OR s.xpres"),
            new Indicator("1.3", "Presumptive TB identified on CXR abnormality without symptoms",
                    "sr.asymptomatic = 'Yes' AND sp.chest_xray_result IN ('TB Presumptive','Positive')", "p.asym AND s.xpres"),
            new Indicator("1.4", "Number of people with presumptive TB received diagnostic testing",
                    "sp.sputum_test_result IS NOT NULL", "s.tested"),
            new Indicator("1.5", "Among those tested (1.4), number received a rapid molecular diagnostic",
                    "sp.sputum_test_result IS NOT NULL", "s.tested"),
            new Indicator("2.0", "Number of people detected with TB",
                    "sp.sputum_test_result = 'TB Positive'", "s.pos"),
            new Indicator("2.1", "TB diagnosed out of presumptive identified only on x-ray (asymptomatic TB)",
                    "sr.asymptomatic = 'Yes' AND sp.chest_xray_result IN ('TB Presumptive','Positive') AND sp.sputum_test_result = 'TB Positive'",
                    "p.asym AND s.xpres AND s.pos"),
            new Indicator("2.2", "Number of bacteriologically confirmed pulmonary TB",
                    "sp.sputum_test_result = 'TB Positive'", "s.pos"),
            new Indicator("3.0", "Number of bacteriologically confirmed TB started on treatment",
                    "sp.sputum_test_result = 'TB Positive' AND cs.treatment_start_date IS NOT NULL", "s.pos AND c.tx"),
            new Indicator("3.1", "Number of bacteriologically negative (clinical TB) started on treatment", "-", null),
            new Indicator("3.2", "Number of extrapulmonary TB started on treatment", "-", null),
            new Indicator("3.3", "Number of all forms of TB cases started treatment", "3.0 + 3.1 + 3.2", null),
            new Indicator("3.4", "Number of new and relapse TB started on treatment",
                    "sr.history_check = '1' AND sp.sputum_test_result = 'TB Positive' AND cs.treatment_start_date IS NOT NULL",
                    "p.hist AND s.pos AND c.tx"),
            new Indicator("4.0", "Number of bact positive pulmonary TB diagnosed (2.2) that received resistance testing for Rifampicin",
                    "sp.sputum_test_result = 'TB Positive' AND sp.mdr_rif_result IS NOT NULL", "s.rif"),
            new Indicator("4.1", "RR/MDR-TB diagnosed", "sp.is_drtb_confirmed = 1", "s.drtb"),
            new Indicator("5.0", "RR/MDR TB started on treatment",
                    "sp.is_drtb_confirmed = 1 AND cs.treatment_start_date IS NOT NULL", "s.drtb AND c.tx"));

    private final NativeQueryRepository db;
    private final GeoService geo;
    private final DashCache cache;
    private final Reporting reporting;
    private final java.util.function.Supplier<java.time.LocalDate> today;

    public TbIndicatorService(NativeQueryRepository db, GeoService geo, DashCache cache) {
        this(db, geo, cache, Reporting.off());
    }

    @Autowired
    public TbIndicatorService(NativeQueryRepository db, GeoService geo, DashCache cache, Reporting reporting) {
        this(db, geo, cache, reporting, () -> java.time.LocalDate.now(com.iemr.tbmja.support.Fmt.IST));
    }

    TbIndicatorService(NativeQueryRepository db, GeoService geo, DashCache cache, Reporting reporting,
                       java.util.function.Supplier<java.time.LocalDate> today) {
        this.db = db;
        this.geo = geo;
        this.cache = cache;
        this.reporting = reporting;
        this.today = today;
    }

    /**
     * Raw counts, one per indicator with logic: keys "people", "i1_0", "i1_1" ... "i5_0" (code with
     * '.' -> '_'). Shared by {@link #indicators} and the screening outcomes tiles. Read from db_reporting
     * when it is ready (then "reportingAsOf" is set), else from the live tables.
     */
    public Map<String, Object> counts(Filters F) {
        return cache.filterMap("tb:indicators", F, () -> {
            Map<String, Object> fast = reporting.attempt("tb.indicators", () -> {
                String asOf = reporting.asOf();
                Map<String, Object> params = new LinkedHashMap<>();
                String agg = aggSql(F, params);
                if (agg == null) params.clear();
                List<Map<String, Object>> rows = db.iemr(agg != null ? agg : reportingSql(F, params), params);
                Map<String, Object> row = rows.isEmpty() ? new LinkedHashMap<>() : new LinkedHashMap<>(rows.get(0));
                row.put("reportingAsOf", asOf);
                return row;
            });
            if (fast != null) return fast;
            return NativeQueryRepository.checked("tb.indicators", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                List<Map<String, Object>> rows = db.iemr(sql(F, params), params);
                return rows.isEmpty() ? new LinkedHashMap<String, Object>() : rows.get(0);
            });
        });
    }

    /**
     * The sub-rows of every indicator: code suffix, name, group, and the condition on one breakdown row (sex = M / F /
     * T / U, age = Y for 15 years or less, O for over 15, U for no birth date). Every screening is done at a community
     * camp, so "At community level" is the whole indicator.
     */
    record Sub(String suffix, String name, String group, String col, String val) { }

    static final List<Sub> SUBS = List.of(
            new Sub("1", "Male", "sex", "sex", "M"),
            new Sub("2", "Female", "sex", "sex", "F"),
            new Sub("3", "≤15 years", "age", "age", "Y"),
            new Sub("4", ">15 years", "age", "age", "O"),
            new Sub("5", "At community level", "setting", null, null),
            new Sub("6", "Transgender", "sex", "sex", "T"),
            new Sub("7", "Sex not recorded", "sex", "sex", "U"),
            new Sub("8", "Age not recorded", "age", "age", "U"));

    /** Month key of breakdown rows whose person has no screening date (only possible with no date range). */
    static final String NO_MONTH = "unknown";

    /** GET /api/tb/dashboard/indicators */
    @SuppressWarnings("unchecked")
    public Map<String, Object> indicators(Filters F) {
        Map<String, Object> data = countsAndBreakdown(F);
        Map<String, Object> counts = data.get("counts") instanceof Map<?, ?> c ? (Map<String, Object>) c : Map.of();
        List<Map<String, Object>> groups = data.get("rows") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        List<String> months = months(F, groups);
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> monthly30 = null;
        List<Map<String, Object>> breakdown30 = null;
        Long sum33 = 0L;
        for (Indicator ind : INDICATORS) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", ind.code());
            m.put("name", ind.name());
            m.put("logic", ind.logic());
            Long value;
            if (ind.code().equals("3.3")) {
                value = sum33;
                m.put("value", value);
                m.put("available", true);
                m.put("partial", true);
                m.put("note", "3.1 and 3.2 have no logic yet, so this is 3.0 only");
                m.put("monthly", monthly30);
                m.put("breakdown", recode(breakdown30, "3.0", "3.3"));
            } else if (ind.sql() == null) {
                m.put("value", null);
                m.put("available", false);
                m.put("note", "No logic defined in the sheet");
                m.put("monthly", null);
                m.put("breakdown", null);
            } else {
                value = Num.l(counts.get(key(ind.code())));
                m.put("value", value);
                m.put("available", true);
                Map<String, Object> monthly = monthly(groups, months, key(ind.code()), null);
                List<Map<String, Object>> breakdown = breakdown(groups, months, ind.code());
                m.put("monthly", monthly);
                m.put("breakdown", breakdown);
                if (ind.code().equals("3.0")) {
                    sum33 = value;
                    monthly30 = monthly;
                    breakdown30 = breakdown;
                }
            }
            // no FCSDS targets are recorded anywhere yet
            m.put("target", null);
            m.put("expectedToday", null);
            out.add(m);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("period", CampService.period(F));
        body.put("people", Num.l(counts.get("people")));
        body.put("reportingAsOf", counts.get("reportingAsOf"));
        body.put("quarter", quarter(F, today.get()));
        body.put("indicators", out);
        Map<String, Object> enumerated;
        Map<String, Object> sputumMonthly;
        try {
            enumerated = enumerated(F, months);
            sputumMonthly = sputumCollectedMonthly(F, months);
        } catch (RuntimeException err) {
            // the extra keys must not fail the indicators: they are null then
            com.iemr.tbmja.support.Log.warn("tb.indicators.extra_failed", com.iemr.tbmja.support.Log.err(err));
            enumerated = null;
            sputumMonthly = null;
        }
        if (enumerated != null) addEnumeratedToRows(out, enumerated);
        body.put("enumerated", enumerated);
        body.put("sputumCollectedMonthly", sputumMonthly);
        return body;
    }

    /**
     * 1.0's sex and age sub-rows get enumerated and coverage from the {@link #enumerated} group of the same key
     * (Male = M, ≤15 years = Y ...). Nothing else on the indicators changes.
     */
    @SuppressWarnings("unchecked")
    private static void addEnumeratedToRows(List<Map<String, Object>> indicators, Map<String, Object> enumerated) {
        for (Map<String, Object> ind : indicators) {
            if (!"1.0".equals(ind.get("code")) || !(ind.get("breakdown") instanceof List<?> rows)) continue;
            for (Object o : rows) {
                Map<String, Object> r = (Map<String, Object>) o;
                String code = String.valueOf(r.get("code"));
                Sub sub = null;
                for (Sub x : SUBS) if (code.equals("1.0." + x.suffix())) sub = x;
                if (sub == null || sub.col() == null) continue;
                Object groups = enumerated.get(sub.col().equals("sex") ? "bySex" : "byAge");
                Object g = groups instanceof Map<?, ?> gm ? gm.get(sub.val()) : null;
                Map<String, Object> group = g instanceof Map<?, ?> ? (Map<String, Object>) g : null;
                r.put("enumerated", group == null ? 0L : group.get("enumerated"));
                r.put("coverage", group == null ? null : group.get("coverage"));
            }
        }
    }

    /**
     * People registered (enumerated) in the area and team, registration date in the range, as /coverage counts
     * them: total, by sex (M F T U), by age on the registration day (Y = 15 or less, O = over 15, U = no birth
     * date) and per registration month; each with screened (reached for screening, any date) and coverage %.
     * Null when db_reporting is not used (hand-built service).
     */
    Map<String, Object> enumerated(Filters F, List<String> months) {
        Map<String, Object> got = cache.filterMap("tb:indicators:enumerated", F, () -> reporting.attempt("tb.enumerated", () -> {
            Map<String, Object> params = new LinkedHashMap<>();
            String where = reporting.areaWhere(F, "a", params);
            if (where != null) {
                // the same people summed from tbmja_agg_reg_area (sex, age on registration, registration day)
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("rows", db.iemr("SELECT a.sex sex, a.r_age age, DATE_FORMAT(a.day, '%Y-%m') month,\n"
                        + "       COALESCE(SUM(a.people), 0) enumerated,\n"
                        + "       COALESCE(SUM(CASE WHEN a.reached = 1 THEN a.people END), 0) screened\n"
                        + "FROM " + reporting.table("tbmja_agg_reg_area") + " a\n"
                        + "WHERE 1 = 1 " + where + " " + GeoService.dateSql("a.day", F) + "\n"
                        + "GROUP BY 1, 2, 3", params));
                return m;
            }
            params.clear();
            String g = "UPPER(IFNULL(m.gender, ''))";
            String sql = "SELECT CASE WHEN " + g + " LIKE 'M%' THEN 'M' WHEN " + g + " LIKE 'F%' THEN 'F' WHEN " + g
                    + " LIKE 'T%' THEN 'T' ELSE 'U' END sex,\n"
                    + "       CASE WHEN m.dob IS NULL THEN 'U' WHEN TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15 THEN 'Y' ELSE 'O' END age,\n"
                    + "       DATE_FORMAT(m.created_date, '%Y-%m') month,\n"
                    + "       COUNT(*) enumerated,\n"
                    + "       COALESCE(SUM(b.reached = 1), 0) screened\n"
                    + "FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                    + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " b ON b.ben_reg_id = m.ben_reg_id\n"
                    + "WHERE 1 = 1 " + reporting.mapWhere(F, "m", params) + " " + GeoService.dateSql("m.created_date", F) + "\n"
                    + "GROUP BY 1, 2, 3";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rows", db.iemr(sql, params));
            return m;
        }));
        if (got == null) return null;
        List<Map<String, Object>> rows = got.get("rows") instanceof List<?> l ? castRows(l) : List.of();
        long[] total = new long[2];
        Map<String, long[]> bySex = new LinkedHashMap<>();
        for (String k : List.of("M", "F", "T", "U")) bySex.put(k, new long[2]);
        Map<String, long[]> byAge = new LinkedHashMap<>();
        for (String k : List.of("Y", "O", "U")) byAge.put(k, new long[2]);
        Map<String, long[]> byMonth = new LinkedHashMap<>();
        for (String mo : months) if (!mo.equals(NO_MONTH)) byMonth.put(mo, new long[2]);
        for (Map<String, Object> r : rows) {
            long e = Num.l(r.get("enumerated"));
            long sc = Num.l(r.get("screened"));
            for (long[] acc : List.of(total,
                    bySex.computeIfAbsent(String.valueOf(r.get("sex")), k -> new long[2]),
                    byAge.computeIfAbsent(String.valueOf(r.get("age")), k -> new long[2]),
                    byMonth.computeIfAbsent(r.get("month") == null ? NO_MONTH : String.valueOf(r.get("month")), k -> new long[2]))) {
                acc[0] += e;
                acc[1] += sc;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>(enumGroup(total));
        out.put("bySex", enumGroups(bySex));
        out.put("byAge", enumGroups(byAge));
        Map<String, long[]> sortedMonths = new java.util.TreeMap<>(byMonth);
        out.put("monthly", enumGroups(sortedMonths));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> castRows(List<?> l) {
        return (List<Map<String, Object>>) l;
    }

    private static Map<String, Object> enumGroup(long[] acc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enumerated", acc[0]);
        m.put("screened", acc[1]);
        m.put("coverage", acc[0] == 0 ? null : Math.round(acc[1] * 1000.0 / acc[0]) / 10.0);
        return m;
    }

    private static Map<String, Object> enumGroups(Map<String, long[]> groups) {
        Map<String, Object> m = new LinkedHashMap<>();
        groups.forEach((k, v) -> m.put(k, enumGroup(v)));
        return m;
    }

    /**
     * Sputum collected (the outcome tile's rule, {@link #sputumReportingSql}) per month of the person's first
     * screening visit in the period, over the indicators' months (0 for a month with nobody). Null when
     * db_reporting is not used.
     */
    Map<String, Object> sputumCollectedMonthly(Filters F, List<String> months) {
        Map<String, Object> got = cache.filterMap("tb:sputumCollected:monthly", F, () -> reporting.attempt("tb.sputumCollected.monthly", () -> {
            Map<String, Object> params = new LinkedHashMap<>();
            PersonDayRows pd = personDayRows(F, params);
            String sql = pd != null
                    ? "SELECT " + pd.month() + " month, COALESCE(SUM(a.people), 0) n\n" + pd.from() + " AND a.sputc = 1\nGROUP BY 1"
                    : null;
            if (sql == null) params.clear();
            if (sql == null) sql = sputumReportingSql(F, params)
                    .replace("SELECT COUNT(*) n\n", "SELECT DATE_FORMAT(p.visit, '%Y-%m') month, COUNT(*) n\n")
                    .replace("  SELECT sc.ben_reg_id ben\n", "  SELECT sc.ben_reg_id ben, " + (Reporting.byRegistration(F)
                            ? "(SELECT MIN(rm.created_date) FROM " + reporting.table("tbmja_fact_ben_map") + " rm WHERE rm.ben_reg_id = sc.ben_reg_id)"
                            : "MIN(sc.visit_date)") + " visit\n")
                    + "\nGROUP BY 1";
            Map<String, Object> m = new LinkedHashMap<>();
            for (Map<String, Object> r : db.iemr(sql, params)) {
                m.put(r.get("month") == null ? NO_MONTH : String.valueOf(r.get("month")), Num.l(r.get("n")));
            }
            return m;
        }));
        if (got == null) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String mo : months) out.put(mo, Num.l(got.get(mo)));
        for (Map.Entry<String, Object> e : got.entrySet()) out.putIfAbsent(e.getKey(), e.getValue());
        return out;
    }

    /**
     * The calendar quarter (Jan-Mar, Apr-Jun, Jul-Sep, Oct-Dec) holding the selected end date, else today: its
     * days, and the days of it passed up to today (start and today both counted; all of a past quarter, 0 of a
     * future one).
     */
    static Map<String, Object> quarter(Filters F, java.time.LocalDate today) {
        java.time.LocalDate at = F.to.isEmpty() ? today : java.time.LocalDate.parse(F.to);
        java.time.LocalDate start = at.withMonth(((at.getMonthValue() - 1) / 3) * 3 + 1).withDayOfMonth(1);
        java.time.LocalDate end = start.plusMonths(3).minusDays(1);
        long days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        long elapsed = today.isBefore(start) ? 0
                : Math.min(days, java.time.temporal.ChronoUnit.DAYS.between(start, today) + 1);
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("from", start.toString());
        q.put("to", end.toString());
        q.put("daysElapsed", elapsed);
        q.put("daysInQuarter", days);
        return q;
    }

    // ------------------------------------------------------------------ breakdown by area

    /** Area levels from the top: request name, db_reporting map column, live column over v / f / t / d, master table. */
    record AreaLevel(String key, String mapCol, String liveCol, String table, String idCol, String nameCol) { }

    static final List<AreaLevel> AREA_LEVELS = List.of(
            new AreaLevel("state", "state_id", "d.NikshayStateID", "m_nikshay_state", "NikshayStateID", "StateName"),
            new AreaLevel("district", "district_id", "t.NikshayDistrictID", "m_nikshay_district", "NikshayDistrictID", "DistrictName"),
            new AreaLevel("tu", "tu_id", "f.NikshayTUID", "m_nikshay_tu", "NikshayTUID", "TUName"),
            new AreaLevel("facility", "facility_id", "v.NikshayFacilityID", "m_nikshay_facility", "NikshayFacilityID", "FacilityName"),
            new AreaLevel("village", "village_id", "v.NikshayVillageID", "m_nikshay_village", "NikshayVillageID", "VillageName"));

    /**
     * The level of the rows: the one asked for, else one step below the deepest area picked (a village shows
     * itself). 400 for an unknown level.
     */
    static AreaLevel areaLevel(Filters F, String level) {
        if (level != null && !level.isBlank()) {
            for (AreaLevel l : AREA_LEVELS) if (l.key().equalsIgnoreCase(level.trim())) return l;
            throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-level");
        }
        String[] picked = {F.state, F.district, F.tu, F.facility, F.village};
        int deepest = -1;
        for (int i = 0; i < picked.length; i++) if (!picked[i].isEmpty()) deepest = i;
        return AREA_LEVELS.get(Math.min(deepest + 1, AREA_LEVELS.size() - 1));
    }

    /**
     * Per area: COUNT(*) enumerated and the screened / presumptive / detected / treated people over g, p, s, c, and of
     * the people screened in the period those with a chest X-ray result (1.1), an abnormal X-ray, sputum collected
     * (the outcome tile) and a sputum / NAAT result (1.4).
     */
    private static final String AREA_SUMS = areaSums();

    private static String areaSums() {
        return "SELECT g.id,\n"
                + "       COUNT(*) enumerated,\n"
                + "       COALESCE(SUM(p.sym = 1 OR p.asym = 1), 0) screened,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND (p.sym = 1 OR s.xpres = 1)), 0) presumptive,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.pos = 1), 0) detected,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.pos = 1 AND c.tx = 1), 0) treated,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.cxr = 1), 0) cxrDone,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.xabn = 1), 0) abnormalCxr,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.sputc = 1), 0) sputum,\n"
                + "       COALESCE(SUM(p.ben IS NOT NULL AND s.tested = 1), 0) naatTested\n";
    }

    /**
     * GET /api/dashboard/breakdown: one row per area of the level, of the people registered in the selected area
     * (enumerated) and, of them, the ones screened (1.0), presumptive (1.2), detected (2.0) and treated (3.0) in
     * the period. coverage = screened / enumerated x 100; yieldPerLakh = detected / screened x 100,000.
     */
    public Map<String, Object> breakdown(Filters F, String levelRaw) {
        AreaLevel level = areaLevel(F, levelRaw);
        Map<String, Object> wrapped = cache.filterMap("tb:breakdown:" + level.key(), F, () -> {
            List<Map<String, Object>> fast = reporting.attempt("tb.breakdown", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                String agg = areaAggSql(F, level, params);
                if (agg != null) return db.iemr(agg, params);
                params.clear();
                return db.iemr(areaReportingSql(F, level, params), params);
            });
            List<Map<String, Object>> rows = fast != null ? fast : NativeQueryRepository.checked("tb.breakdown", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                return db.iemr(areaSql(F, level, params), params);
            });
            Map<String, String> names = areaNames(level, rows);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Object id = r.get("id");
                if (id == null) continue;   // address village not in the Nikshay masters
                out.add(areaRow(String.valueOf(Num.l(id)), names.get(String.valueOf(Num.l(id))), r));
            }
            out.sort(AREA_ORDER);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rows", out);
            return m;
        });
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("level", level.key());
        body.put("period", CampService.period(F));
        body.put("rows", wrapped == null ? List.of() : wrapped.get("rows"));
        body.put("totals", areaTotals(wrapped == null ? null : wrapped.get("rows")));
        return body;
    }

    /**
     * The breakdown's row order: most screened first, then by area id, so the order (and so each page of it) is
     * the same on every computation, whatever order the query returned equal rows in.
     */
    static final java.util.Comparator<Map<String, Object>> AREA_ORDER =
            java.util.Comparator.<Map<String, Object>>comparingLong(r -> -Num.l(r.get("screened")))
                    .thenComparingLong(r -> Num.l(r.get("id")));

    /**
     * Sums of the rows (each person is in one area, so the rows add up): enumerated, screened, presumptive,
     * detected, treated, cxrDone, abnormalCxr, sputum, naatTested, then coverage and yieldPerLakh worked out as on a row.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> areaTotals(Object rowsObj) {
        List<Map<String, Object>> rows = rowsObj instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("areas", rows.size());
        for (String k : List.of("enumerated", "screened", "presumptive", "detected", "treated", "cxrDone", "abnormalCxr",
                "sputum", "naatTested")) {
            long sum = 0;
            for (Map<String, Object> r : rows) sum += Num.l(r.get(k));
            t.put(k, sum);
        }
        long enumerated = Num.l(t.get("enumerated"));
        long screened = Num.l(t.get("screened"));
        long detected = Num.l(t.get("detected"));
        t.put("coverage", enumerated == 0 ? null : Math.round(screened * 1000.0 / enumerated) / 10.0);
        t.put("yieldPerLakh", screened == 0 ? null : Math.round(detected * 1_000_000.0 / screened) / 10.0);
        return t;
    }

    static Map<String, Object> areaRow(String id, String name, Map<String, Object> r) {
        long enumerated = Num.l(r.get("enumerated"));
        long screened = Num.l(r.get("screened"));
        long detected = Num.l(r.get("detected"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("screened", screened);
        m.put("enumerated", enumerated);
        m.put("coverage", enumerated == 0 ? null : Math.round(screened * 1000.0 / enumerated) / 10.0);
        m.put("presumptive", Num.l(r.get("presumptive")));
        m.put("detected", detected);
        m.put("treated", Num.l(r.get("treated")));
        for (String k : List.of("cxrDone", "abnormalCxr", "sputum", "naatTested")) m.put(k, Num.l(r.get(k)));
        m.put("yieldPerLakh", screened == 0 ? null : Math.round(detected * 1_000_000.0 / screened) / 10.0);
        return m;
    }

    /** Area names from the Nikshay master of the level. */
    private Map<String, String> areaNames(AreaLevel level, List<Map<String, Object>> rows) {
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> r : rows) if (r.get("id") != null) ids.add(Num.l(r.get("id")));
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i += 1000) {
            List<Long> part = ids.subList(i, Math.min(ids.size(), i + 1000));
            String sql = "SELECT " + level.idCol() + " id, MAX(" + level.nameCol() + ") name FROM " + db.iemrDb() + "." + level.table()
                    + "\nWHERE " + level.idCol() + " IN (:ids) GROUP BY " + level.idCol();
            for (Map<String, Object> r : db.iemr(sql, Map.of("ids", part))) {
                out.put(String.valueOf(Num.l(r.get("id"))), r.get("name") == null ? null : String.valueOf(r.get("name")));
            }
        }
        return out;
    }

    /**
     * {@link #areaReportingSql}'s columns after enumerated, each as its condition on tbmja_agg_area_screen (the
     * {@link #AGG} form: "a person with a day of kind k in the period") and on tbmja_agg_area_reg (by registration
     * date: screening on any date, any_scr, as p.ben IS NOT NULL).
     */
    record AreaSum(String key, String screenDay, String byReg) { }

    static final List<AreaSum> AREA_AGG = List.of(
            new AreaSum("screened", "a.kind = 4", "a.sym = 1 OR a.asym = 1"),
            new AreaSum("presumptive", "(a.kind = 0 AND a.xpres = 1) OR (a.kind = 1 AND a.xpres = 0)",
                    "a.any_scr = 1 AND (a.sym = 1 OR a.xpres = 1)"),
            new AreaSum("detected", "a.kind = 0 AND a.pos = 1", "a.any_scr = 1 AND a.pos = 1"),
            new AreaSum("treated", "a.kind = 0 AND a.pos = 1 AND a.tx = 1", "a.any_scr = 1 AND a.pos = 1 AND a.tx = 1"),
            new AreaSum("cxrDone", "a.kind = 0 AND a.cxr = 1", "a.any_scr = 1 AND a.cxr = 1"),
            new AreaSum("abnormalCxr", "a.kind = 0 AND a.xabn = 1", "a.any_scr = 1 AND a.xabn = 1"),
            new AreaSum("sputum", "a.kind = 0 AND a.sputc = 1", "a.any_scr = 1 AND a.sputc = 1"),
            new AreaSum("naatTested", "a.kind = 0 AND a.tested = 1", "a.any_scr = 1 AND a.tested = 1"));

    /**
     * {@link #areaReportingSql} as sums over the nightly area tables (Reporting.areaWhere); null when F needs the
     * per-person query. Enumerated: the people of tbmja_agg_area_reg (registered in the period, by registration
     * date); the rest: the people first in the period on tbmja_agg_area_screen, or by registration date their
     * flags on tbmja_agg_area_reg. Each person is in one area, so per area the sums are the per-person counts.
     */
    String areaAggSql(Filters F, AreaLevel level, Map<String, Object> params) {
        String where = reporting.areaWhere(F, "a", params);
        if (where == null) return null;
        String id = "a." + level.mapCol();
        String reg = reporting.table("tbmja_agg_area_reg");
        List<String> sums = new ArrayList<>();
        if (Reporting.byRegistration(F)) {
            for (AreaSum k : AREA_AGG) sums.add("COALESCE(SUM(CASE WHEN " + k.byReg() + " THEN a.people END), 0) " + k.key());
            return "SELECT " + id + " id,\n       COALESCE(SUM(a.people), 0) enumerated,\n       " + String.join(",\n       ", sums) + "\n"
                    + "FROM " + reg + " a\n"
                    + "WHERE 1 = 1 " + GeoService.dateSql("a.reg_day", F) + " " + where + "\n"
                    + "GROUP BY " + id;
        }
        List<String> zeros = new ArrayList<>();
        List<String> totals = new ArrayList<>();
        for (AreaSum k : AREA_AGG) {
            sums.add("COALESCE(SUM(CASE WHEN " + k.screenDay() + " THEN a.people END), 0) " + k.key());
            zeros.add("0 " + k.key());
            totals.add("SUM(x." + k.key() + ") " + k.key());
        }
        return "SELECT x.id, SUM(x.enumerated) enumerated,\n       " + String.join(",\n       ", totals) + "\n"
                + "FROM (\n"
                + "  SELECT " + id + " id, SUM(a.people) enumerated, " + String.join(", ", zeros) + "\n"
                + "  FROM " + reg + " a\n"
                + "  WHERE 1 = 1 " + where + "\n"
                + "  GROUP BY " + id + "\n"
                + "  UNION ALL\n"
                + "  SELECT " + id + " id, 0 enumerated,\n         " + String.join(",\n         ", sums) + "\n"
                + "  FROM " + reporting.table("tbmja_agg_area_screen") + " a\n"
                + "  WHERE " + firstInRange("a", F) + " " + where + "\n"
                + "  GROUP BY " + id + "\n"
                + ") x\n"
                + "GROUP BY x.id";
    }

    /** {@link #breakdown} on db_reporting: each person's area from their mapping row (tbmja_fact_ben_map). */
    String areaReportingSql(Filters F, AreaLevel level, Map<String, Object> params) {
        // dateBasis=registration: the people registered in the period, their screening rows on any date
        String where = reporting.mapWhere(F, "m", params) + " " + Reporting.regDate("m", F);
        return AREA_SUMS
                + "FROM (\n"
                + "  SELECT m.ben_reg_id ben, MAX(m." + level.mapCol() + ") id\n"
                + "  FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                + "  WHERE 1 = 1 " + where + "\n"
                + "  GROUP BY m.ben_reg_id\n"
                + ") g\n"
                + "LEFT JOIN (\n"
                + "  SELECT sc.ben_reg_id ben, MAX(sc.sym_yes) sym, MAX(sc.asym_yes) asym\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "  WHERE 1 = 1 " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  GROUP BY sc.ben_reg_id\n"
                + ") p ON p.ben = g.ben\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " s ON s.ben_reg_id = g.ben\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " c ON c.ben_reg_id = g.ben\n"
                + "GROUP BY g.id";
    }

    /** {@link #breakdown} on the live tables: each person's area from their address village up the Nikshay masters. */
    String areaSql(Filters F, AreaLevel level, Map<String, Object> params) {
        String I = db.iemrDb();
        String D = db.identityDb();
        SqlPart place = geo.permFilterSql(F, "ad");
        params.putAll(place.params());
        return AREA_SUMS
                + "FROM (\n"
                + "  SELECT mp.BenRegId ben, MAX(" + level.liveCol() + ") id\n"
                + "  FROM " + D + ".i_beneficiarymapping mp\n"
                + "  JOIN " + D + ".i_beneficiaryaddress ad ON " + IdentityKeys.address(D, "ad", "mp") + " AND ad.Deleted = 0\n"
                + "  LEFT JOIN " + I + ".m_nikshay_village v ON v.NikshayVillageID = ad.PermVillageId\n"
                + "  LEFT JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID\n"
                + "  LEFT JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID\n"
                + "  LEFT JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID\n"
                + "  WHERE mp.Deleted = 0 AND mp.BenRegId IS NOT NULL\n"
                + "    " + place.sql() + "\n"
                + "  GROUP BY mp.BenRegId\n"
                + ") g\n"
                + "LEFT JOIN (\n"
                + "  SELECT sr.ben_reg_id ben, MAX(sr.sympotomatic = 'Yes') sym, MAX(sr.asymptomatic = 'Yes') asym\n"
                + "  FROM " + I + ".tb_screening sr\n"
                + "  WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL\n"
                + "    " + GeoService.dateSql("sr.visit_date", F) + "\n"
                + "  GROUP BY sr.ben_reg_id\n"
                + ") p ON p.ben = g.ben\n"
                + "LEFT JOIN (\n"
                + "  SELECT sp.benRegID ben,\n"
                + "         MAX(sp.chest_xray_result IN ('TB Presumptive', 'Positive')) xpres,\n"
                + "         MAX(sp.sputum_test_result = 'TB Positive') pos,\n"
                + "         MAX(sp.chest_xray_result IS NOT NULL) cxr,\n"
                + "         COALESCE(MAX(" + Reporting.abnormalCxr("sp.chest_xray_result") + "), 0) xabn,\n"
                + "         MAX(sp.is_sputum_collected = 1) sputc,\n"
                + "         MAX(sp.sputum_test_result IS NOT NULL) tested\n"
                + "  FROM " + I + ".tb_suspected sp\n"
                + "  WHERE sp.benRegID IS NOT NULL\n"
                + "  GROUP BY sp.benRegID\n"
                + ") s ON s.ben = g.ben\n"
                + "LEFT JOIN (\n"
                + "  SELECT cs.benRegID ben, MAX(cs.treatment_start_date IS NOT NULL) tx\n"
                + "  FROM " + I + ".tb_confirmed_cases cs\n"
                + "  WHERE cs.benRegID IS NOT NULL\n"
                + "  GROUP BY cs.benRegID\n"
                + ") c ON c.ben = g.ben\n"
                + "GROUP BY g.id";
    }

    /**
     * Camp villages (Nikshay village ids) whose coverage in the selected area and dates is below the threshold:
     * people screened / people registered in the village x 100. A village with nobody registered is not counted.
     */
    public long mopUpVillages(Filters F, java.util.Set<Integer> villages, int threshold) {
        return mopUpVillageList(F, villages, threshold).size();
    }

    /**
     * {@link #mopUpVillages} as a list, one row per village (lowest coverage first): villageId, villageName,
     * enumerated (people registered in the village), screened, coverage, from the village breakdown.
     */
    public List<Map<String, Object>> mopUpVillageList(Filters F, java.util.Set<Integer> villages, int threshold) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (villages == null || villages.isEmpty()) return out;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) breakdown(F, "village").get("rows");
        for (Map<String, Object> r : rows) {
            Object cov = r.get("coverage");
            if (cov == null) continue;
            Integer id;
            try {
                id = Integer.valueOf(String.valueOf(r.get("id")));
            } catch (NumberFormatException e) {
                continue;
            }
            if (!villages.contains(id) || Num.d(cov) >= threshold) continue;
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("villageId", id);
            v.put("villageName", r.get("name"));
            v.put("enumerated", Num.l(r.get("enumerated")));
            v.put("screened", Num.l(r.get("screened")));
            v.put("coverage", cov);
            out.add(v);
        }
        out.sort((a, b) -> Double.compare(Num.d(a.get("coverage")), Num.d(b.get("coverage"))));
        return out;
    }

    /**
     * People with a screening visit in the period (the indicators' people) who have any tb_suspected row with
     * is_sputum_collected = 1. From db_reporting when it is ready, else live.
     */
    // ------------------------------------------------------------------ follow-up lists

    /**
     * A follow-up list: people screened in the period who are stuck at a step of the cascade. {@code key} is the
     * beneficiary list's outcome that lists them; {@code agg} counts them on tbmja_agg_screen_day (as {@link #AGG})
     * and {@code person} on {@link #reportingSql}'s per-person rows (p, s = tbmja_fact_ben).
     */
    public record Gap(String key, String label, String rule, String agg, String person) { }

    /** Presumptive TB (1.2) on tbmja_agg_screen_day, as {@link #AGG}. */
    private static final String PRESUMPTIVE_AGG = "((a.kind = 0 AND a.xpres = 1) OR (a.kind = 1 AND a.xpres = 0))";

    /**
     * How a follow-up list is worked out, in plain words for the user (sent in the response's explanation, one
     * metric per list, as the other dashboard APIs; see TbExplanations.followup): {@code formula} the
     * list as indicators of the sheet, {@code sheetBasis} what comes from "Logic and Formulas" and what is the
     * dashboard's own rule, {@code conditions} every condition a person must meet, {@code ageingRule} how the
     * waiting days are counted.
     */
    public record GapLogic(String formula, String sheetBasis, List<String> conditions, String ageingRule) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("formula", formula);
            m.put("sheetBasis", sheetBasis);
            m.put("conditions", conditions);
            m.put("ageingRule", ageingRule);
            return m;
        }
    }

    private static final String SCREENED_IN_PERIOD = "Has a TB screening visit in the selected area and dates "
            + "(use dates=all for the whole campaign); with dateBasis=registration, was registered in the selected "
            + "dates instead and has a TB screening visit on any date.";
    private static final String PRESUMPTIVE = "Presumptive TB (1.2): reported TB symptoms in screening, or chest X-ray "
            + "result is TB Presumptive or Positive.";
    private static final String AGE_SCREEN = "Days since the person's last TB screening visit counted in the list "
            + "(they are not diagnosed yet, so there is no diagnosis date), in buckets 0-7, 8-14, 15-30 and 31+ days.";

    /** {@link GapLogic} of each follow-up list, by key. */
    public static final Map<String, GapLogic> GAP_LOGIC = Map.of(
            "noSputum", new GapLogic("1.2 with no sputum sample recorded",
                    "Presumptive TB (1.2) is from the Logic and Formulas sheet; \"no sputum sample\" is the dashboard's own rule (not in the sheet).",
                    List.of(SCREENED_IN_PERIOD, PRESUMPTIVE,
                            "No sputum sample on any of the person's records: not marked sputum collected, no sputum submission "
                                    + "or collection date, and no sputum / Truenat result."),
                    AGE_SCREEN),
            "noCxr", new GapLogic("1.2 with no chest X-ray recorded",
                    "Presumptive TB (1.2) is from the Logic and Formulas sheet; \"no chest X-ray\" is the dashboard's own rule (not in the sheet).",
                    List.of(SCREENED_IN_PERIOD, PRESUMPTIVE,
                            "No chest X-ray on any of the person's records: not marked X-ray done (suspected TB or digital "
                                    + "X-ray) and no X-ray result."),
                    AGE_SCREEN),
            "noNaat", new GapLogic("Sputum sample recorded with no NAAT (Truenat) result",
                    "The dashboard's own rule (not in the Logic and Formulas sheet).",
                    List.of(SCREENED_IN_PERIOD,
                            "A sputum sample is recorded: marked sputum collected, a sputum submission or collection date, "
                                    + "or a sputum / Truenat result.",
                            "No sputum / Truenat (NAAT) result on any of the person's records."),
                    AGE_SCREEN),
            "noDrtbTx", new GapLogic("4.1 − 5.0",
                    "From the Logic and Formulas sheet: RR/MDR-TB diagnosed (4.1) less RR/MDR-TB started on treatment (5.0).",
                    List.of(SCREENED_IN_PERIOD,
                            "RR/MDR-TB diagnosed (4.1): drug-resistant TB confirmed on a suspected-TB record.",
                            "No treatment start date on any of the person's confirmed-case records (not counted in 5.0)."),
                    "Days since the person was first recorded as RR/MDR-TB diagnosed (the visit date of that record; the last "
                            + "screening visit if it has none), in buckets 0-7, 8-14, 15-30 and 31+ days."),
            "noTx", new GapLogic("2.0 − 3.0",
                    "From the Logic and Formulas sheet: TB detected (2.0) less bacteriologically confirmed TB started on treatment (3.0).",
                    List.of(SCREENED_IN_PERIOD,
                            "TB detected (2.0): sputum test result is TB Positive on a suspected-TB record.",
                            "No treatment start date on any of the person's confirmed-case records (not counted in 3.0)."),
                    "Days since the person's first TB Positive result (the visit date of that record; the last screening "
                            + "visit if it has none), in buckets 0-7, 8-14, 15-30 and 31+ days."));

    public static final List<Gap> GAPS = List.of(
            new Gap("noSputum", "Presumptive TB, sputum not collected",
                    "Presumptive TB (1.2) with no record of a sputum sample: sputum collected, a sputum submission or"
                            + " collection date, or a sputum / Truenat result.",
                    PRESUMPTIVE_AGG + " AND a.sput = 0", "(p.sym OR s.xpres) AND s.sput = 0"),
            new Gap("noCxr", "Presumptive TB, chest X-ray not done",
                    "Presumptive TB (1.2) with no record of a chest X-ray: X-ray done or an X-ray result.",
                    PRESUMPTIVE_AGG + " AND a.cxrd = 0", "(p.sym OR s.xpres) AND s.cxrd = 0"),
            new Gap("noNaat", "Sputum collected, NAAT result not recorded",
                    "People with a record of a sputum sample but no sputum / Truenat (NAAT) result.",
                    "a.kind = 0 AND a.sput = 1 AND a.naat = 0", "s.sput = 1 AND s.naat = 0"),
            new Gap("noDrtbTx", "RR/MDR-TB not started on DR-TB treatment",
                    "RR/MDR-TB diagnosed (4.1) with no treatment start date: 4.1 less 5.0.",
                    "a.kind = 0 AND a.drtb = 1 AND a.tx = 0", "s.drtb = 1 AND s.tx = 0"),
            new Gap("noTx", "TB detected, treatment not started",
                    "TB detected (2.0) with no treatment start date: 2.0 less 3.0.",
                    "a.kind = 0 AND a.pos = 1 AND a.tx = 0", "s.pos = 1 AND s.tx = 0"));

    /**
     * GET /api/tb/dashboard/followup: each follow-up list with its count for the scope, area and dates (people
     * screened in the period, as the indicators). Read from db_reporting only.
     */
    public Map<String, Object> gapCounts(Filters F) {
        Map<String, Object> counts = gapCountRow(F);
        Map<String, Object> extra;
        try {
            extra = gapExtras(F);
        } catch (RuntimeException err) {
            // the extra keys must not fail the list counts: they are null then
            com.iemr.tbmja.support.Log.warn("tb.gaps.extra_failed", com.iemr.tbmja.support.Log.err(err));
            extra = null;
        }
        // counts and extras must come from the same db_reporting run: a nightly run published between the two
        // reads (it evicts the cache) gives extras of the new run. Read the counts again, once; still apart: no extras.
        if (extra != null && !java.util.Objects.equals(extra.get("reportingAsOf"), counts.get("reportingAsOf"))) {
            counts = gapCountRow(F);
            if (!java.util.Objects.equals(extra.get("reportingAsOf"), counts.get("reportingAsOf"))) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("countsAsOf", counts.get("reportingAsOf"));
                f.put("extrasAsOf", extra.get("reportingAsOf"));
                com.iemr.tbmja.support.Log.warn("tb.gaps.snapshot_changed", f);
                extra = null;
            }
        }
        List<Map<String, Object>> lists = new ArrayList<>();
        for (Gap g : GAPS) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("key", g.key());
            one.put("label", g.label());
            one.put("count", Num.l(counts.get(g.key())));
            one.put("rule", g.rule());
            one.put("listOutcome", g.key());
            lists.add(one);
        }
        for (Map<String, Object> one : lists) {
            String k = String.valueOf(one.get("key"));
            Map<String, Object> ageing = extra == null ? null : asMap(asMap(extra.get("ageing")).get(k));
            one.put("over14Days", ageing == null ? null : Num.l(ageing.get("15-30")) + Num.l(ageing.get("31+")));
            one.put("ageing", ageing);
            one.put("ageingFrom", AGEING_FROM.getOrDefault(k, "lastScreeningDate"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lists", lists);
        out.put("ageingBuckets", AGEING_BUCKETS);
        out.put("byDistrict", extra == null ? null : extra.get("byDistrict"));
        out.put("teamBacklog", extra == null ? null : extra.get("teamBacklog"));
        out.put("reportingAsOf", counts.get("reportingAsOf"));
        return out;
    }

    /** The follow-up list counts (one key per list) and the db_reporting run they were read from (reportingAsOf). */
    private Map<String, Object> gapCountRow(Filters F) {
        return cache.filterMap("tb:gaps", F, () -> {
            Map<String, Object> fast = reporting.attempt("tb.gaps", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                String sql = gapAggSql(F, params);
                if (sql == null) {
                    params.clear();
                    sql = gapReportingSql(F, params);
                }
                List<Map<String, Object>> rows = db.iemr(sql, params);
                Map<String, Object> row = rows.isEmpty() ? new LinkedHashMap<>() : new LinkedHashMap<>(rows.get(0));
                row.put("reportingAsOf", reporting.asOf());
                return row;
            });
            if (fast == null) throw new com.iemr.tbmja.web.PageSupport.ApiError(503, "reporting-not-ready");
            return fast;
        });
    }

    /** Days since the person's last screening visit in the period, as the ageing buckets of each follow-up list. */
    static final List<String> AGEING_BUCKETS = List.of("0-7", "8-14", "15-30", "31+");

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    /**
     * The extra follow-up keys, from db_reporting (null when it is not ready): ageing per list (how many days ago
     * the person's last screening visit in the period was), and the list counts per district (byDistrict) and per
     * camp team (teamBacklog). byDistrict and teamBacklog are null when the pre-computed tables cannot answer F.
     */
    private Map<String, Object> gapExtras(Filters F) {
        return cache.filterMap("tb:gaps:extra:v3", F, () -> reporting.attempt("tb.gaps.extra", () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("reportingAsOf", reporting.asOf());
            Map<String, Object> params = new LinkedHashMap<>();
            String ageingSql = gapAgeingAggSql(F, params);
            if (ageingSql == null) {
                params.clear();
                ageingSql = gapAgeingSql(F, params);
            }
            Map<String, Object> row = db.iemr(ageingSql, params).stream().findFirst().orElse(Map.of());
            Map<String, Object> ageing = new LinkedHashMap<>();
            for (Gap g : GAPS) {
                Map<String, Object> b = new LinkedHashMap<>();
                for (int i = 0; i < AGEING_BUCKETS.size(); i++) b.put(AGEING_BUCKETS.get(i), Num.l(row.get(g.key() + "_" + i)));
                ageing.put(g.key(), b);
            }
            m.put("ageing", ageing);
            m.put("byDistrict", gapGroups(F, "a.district_id", null, "", "districtId", "districtName"));
            // a vanset can hold several teams: keep only the joined member(s) the team filter allows
            m.put("teamBacklog", gapGroups(F, "vs.van_id", "JOIN " + reporting.table("tbmja_dim_vanset")
                    + " vs ON vs.vanset_id = a.vanset_id", GeoService.teamSql("vs.van_id", F), "teamId", "teamName"));
            return m;
        }));
    }

    /**
     * The date each follow-up list's ageing counts from ({@link #AGEING_FROM} names it in the response):
     * noTx from the TB positive date (first tb_suspected row with sputum_test_result = 'TB Positive', the row
     * of indicator 2.0), noDrtbTx from the RR/MDR-TB diagnosed date (first row with is_drtb_confirmed = 1, 4.1),
     * the lists before diagnosis from the last screening visit in the period. A diagnosis row with no visit_date
     * falls back to the last screening visit.
     */
    private static String ageingFrom(String gapKey) {
        return switch (gapKey) {
            case "noTx" -> "COALESCE(dx.pos_day, p.last)";
            case "noDrtbTx" -> "COALESCE(dx.drtb_day, p.last)";
            default -> "p.last";
        };
    }

    /** Response value of "ageingFrom" per follow-up list (see {@link #ageingFrom}). */
    static final Map<String, String> AGEING_FROM = Map.of(
            "noTx", "tbPositiveDate", "noDrtbTx", "drtbDiagnosedDate");

    /** One SUM per follow-up list and ageing bucket over the per-person rows of {@link #reportingSql}. */
    String gapAgeingSql(Filters F, Map<String, Object> params) {
        String base = reportingSql(F, params);
        String from = base.substring(sumsSql().length())
                .replace("MAX(sc.hist) hist\n", "MAX(sc.hist) hist, MAX(DATE(sc.visit_date)) last\n")
                // each person's first TB positive and first RR/MDR-TB diagnosed day (tb_suspected.visit_date)
                + "\nLEFT JOIN (\n"
                + "  SELECT sp.benRegID ben,\n"
                + "         MIN(CASE WHEN sp.sputum_test_result = 'TB Positive' THEN DATE(sp.visit_date) END) pos_day,\n"
                + "         MIN(CASE WHEN sp.is_drtb_confirmed = 1 THEN DATE(sp.visit_date) END) drtb_day\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_suspected") + " sp\n"
                + "  WHERE sp.benRegID IS NOT NULL AND (sp.sputum_test_result = 'TB Positive' OR sp.is_drtb_confirmed = 1)\n"
                + "  GROUP BY sp.benRegID\n"
                + ") dx ON dx.ben = p.ben";
        List<String> sums = new ArrayList<>();
        for (Gap g : GAPS) {
            String days = "DATEDIFF(CURDATE(), " + ageingFrom(g.key()) + ")";
            String[] bucket = {days + " <= 7", days + " BETWEEN 8 AND 14", days + " BETWEEN 15 AND 30", days + " > 30"};
            for (int i = 0; i < bucket.length; i++) {
                sums.add("COALESCE(SUM((" + g.person() + ") AND " + bucket[i] + "), 0) " + g.key() + "_" + i);
            }
        }
        return "SELECT " + String.join(",\n       ", sums) + "\n" + from;
    }

    /**
     * {@link #gapAgeingSql} as sums over tbmja_agg_gap_age (Reporting.areaWhere; null when it cannot answer F): each
     * person on the row of their last screening day in the period (the next one after it, or none), as p.last;
     * p.sym ("symptomatic in the period") is their latest symptomatic day up to it being in the period. By
     * registration date: their last day of all, the people registered in the period.
     */
    String gapAgeingAggSql(Filters F, Map<String, Object> params) {
        String where = reporting.areaWhere(F, "a", params);
        if (where == null) return null;
        boolean all = Reporting.byRegistration(F) || (F.from.isEmpty() && F.to.isEmpty());
        String last;
        String sym;
        if (all) {
            last = "a.next_day IS NULL " + (Reporting.byRegistration(F) ? GeoService.dateSql("a.reg_day", F) : "");
            sym = "a.sym_seen = 1";
        } else {
            last = (F.to.isEmpty() ? "a.next_day IS NULL" : "(a.next_day IS NULL OR a.next_day >= DATE_ADD(:to, INTERVAL 1 DAY))")
                    + " " + GeoService.dateSql("a.day", F);
            sym = F.from.isEmpty() ? "a.sym_upto IS NOT NULL" : "a.sym_upto >= :from";
        }
        List<String> sums = new ArrayList<>();
        for (Gap g : GAPS) {
            String person = g.person().replace("p.sym", "(" + sym + ")").replaceAll("\\b[sc]\\.", "a.");
            String days = "DATEDIFF(CURDATE(), " + ageingFrom(g.key()).replace("dx.", "a.").replace("p.last", "a.day") + ")";
            String[] bucket = {days + " <= 7", days + " BETWEEN 8 AND 14", days + " BETWEEN 15 AND 30", days + " > 30"};
            for (int i = 0; i < bucket.length; i++) {
                sums.add("COALESCE(SUM(CASE WHEN (" + person + ") AND " + bucket[i] + " THEN a.people END), 0) " + g.key() + "_" + i);
            }
        }
        return "SELECT " + String.join(",\n       ", sums) + "\n"
                + "FROM " + reporting.table("tbmja_agg_gap_age") + " a\n"
                + "WHERE " + last.trim() + " " + where;
    }

    /**
     * The follow-up list counts per {@code groupCol} over the pre-computed rows of {@link #aggFrom} (with {@code join}),
     * named from the Nikshay district / van masters; rows with no list count are left out, the biggest total first.
     * Null when those tables cannot answer F. {@code groupCond} is an extra condition on the group column ("" for none).
     */
    private List<Map<String, Object>> gapGroups(Filters F, String groupCol, String join, String groupCond,
                                                String idKey, String nameKey) {
        Map<String, Object> params = new LinkedHashMap<>();
        AggFrom from = aggFrom(F, params);
        if (from == null) return null;
        List<String> sums = new ArrayList<>();
        for (Gap g : GAPS) sums.add("COALESCE(SUM(CASE WHEN " + from.cond(g.agg(), g.person()) + " THEN a.people END), 0) " + g.key());
        // "FROM <table> a\nWHERE ...": the join goes between the two lines
        int nl = from.sql().indexOf('\n');
        String sql = "SELECT " + groupCol + " id,\n       " + String.join(",\n       ", sums) + "\n"
                + from.sql().substring(0, nl + 1)
                + (join == null ? "" : join + "\n")
                + from.sql().substring(nl + 1) + " AND " + groupCol + " IS NOT NULL"
                + (groupCond.isEmpty() ? "" : " " + groupCond) + "\n"
                + "GROUP BY " + groupCol;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : db.iemr(sql, params)) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put(idKey, Num.l(r.get("id")));
            long total = 0;
            for (Gap g : GAPS) {
                long n = Num.l(r.get(g.key()));
                o.put(g.key(), n);
                total += n;
            }
            o.put("total", total);
            if (total > 0) rows.add(o);
        }
        rows.sort((x, y) -> Long.compare(Num.l(y.get("total")), Num.l(x.get("total"))));
        List<Map<String, Object>> named = new ArrayList<>();
        for (Map<String, Object> r : geo.lookupGeoNames(rows)) {
            r.remove("label");
            named.add(r);
        }
        return named;
    }

    /** {@link #gapCounts} as sums over tbmja_agg_screen_day; null when F needs the per-person tables. */
    String gapAggSql(Filters F, Map<String, Object> params) {
        AggFrom from = aggFrom(F, params);
        if (from == null) return null;
        List<String> sums = new ArrayList<>();
        for (Gap g : GAPS) sums.add("COALESCE(SUM(CASE WHEN " + from.cond(g.agg(), g.person()) + " THEN a.people END), 0) " + g.key());
        return "SELECT " + String.join(",\n       ", sums) + "\n" + from.sql();
    }

    /** {@link #gapCounts} over the per-person rows of {@link #reportingSql}. */
    String gapReportingSql(Filters F, Map<String, Object> params) {
        List<String> sums = new ArrayList<>();
        for (Gap g : GAPS) sums.add("COALESCE(SUM(" + g.person() + "), 0) " + g.key());
        return "SELECT " + String.join(",\n       ", sums) + "\n" + reportingSql(F, params).substring(sumsSql().length());
    }

    public long sputumCollected(Filters F) {
        Map<String, Object> row = cache.filterMap("tb:sputumCollected", F, () -> {
            Map<String, Object> fast = reporting.attempt("tb.sputumCollected", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                PersonDayRows pd = personDayRows(F, params);
                if (pd == null) params.clear();
                String sql = pd != null ? "SELECT COALESCE(SUM(a.people), 0) n\n" + pd.from() + " AND a.sputc = 1"
                        : sputumReportingSql(F, params);
                List<Map<String, Object>> rows = db.iemr(sql, params);
                return rows.isEmpty() ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(rows.get(0));
            });
            if (fast != null) return fast;
            return NativeQueryRepository.checked("tb.sputumCollected", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                List<Map<String, Object>> rows = db.iemr(sputumSql(F, params), params);
                return rows.isEmpty() ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(rows.get(0));
            });
        });
        return Num.l(row == null ? null : row.get("n"));
    }

    String sputumReportingSql(Filters F, Map<String, Object> params) {
        String where = reporting.mapWhere(F, "m", params);
        return "SELECT COUNT(*) n\n"
                + "FROM (\n"
                + "  SELECT sc.ben_reg_id ben\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "  WHERE EXISTS (SELECT 1 FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                + "                WHERE m.ben_reg_id = sc.ben_reg_id " + where + " " + Reporting.regDate("m", F) + ")\n"
                + "    " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  GROUP BY sc.ben_reg_id\n"
                + ") p\n"
                + "WHERE EXISTS (SELECT 1 FROM " + reporting.table("tbmja_fact_tb_suspected") + " sp\n"
                + "              WHERE sp.benRegID = p.ben AND sp.is_sputum_collected = 1)";
    }

    String sputumSql(Filters F, Map<String, Object> params) {
        String I = db.iemrDb();
        String D = db.identityDb();
        SqlPart place = geo.permFilterSql(F, "ad");
        params.putAll(place.params());
        return "SELECT COUNT(*) n\n"
                + "FROM (\n"
                + "  SELECT sr.ben_reg_id ben\n"
                + "  FROM " + I + ".tb_screening sr\n"
                + "  JOIN " + D + ".i_beneficiarymapping mp ON mp.BenRegId = sr.ben_reg_id AND mp.Deleted = 0\n"
                + "  JOIN " + D + ".i_beneficiaryaddress ad ON " + IdentityKeys.address(D, "ad", "mp") + " AND ad.Deleted = 0\n"
                + "  WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL\n"
                + "    " + GeoService.dateSql("sr.visit_date", F) + "\n"
                + "    " + place.sql() + "\n"
                + "  GROUP BY sr.ben_reg_id\n"
                + ") p\n"
                + "WHERE EXISTS (SELECT 1 FROM " + I + ".tb_suspected sp WHERE sp.benRegID = p.ben AND sp.is_sputum_collected = 1)";
    }

    /** The sub-rows of one indicator: each a sum of the breakdown rows that match it, in total and per month. */
    static List<Map<String, Object>> breakdown(List<Map<String, Object>> groups, List<String> months, String code) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Sub sub : SUBS) {
            Map<String, Object> monthly = monthly(groups, months, key(code), sub);
            long total = 0;
            for (Object v : monthly.values()) total += Num.l(v);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", code + "." + sub.suffix());
            r.put("name", sub.name());
            r.put("group", sub.group());
            r.put("value", total);
            r.put("monthly", monthly);
            out.add(r);
        }
        return out;
    }

    /** Column {@code k} summed per month over the breakdown rows matching {@code sub} (null = all rows); 0 for empty months. */
    static Map<String, Object> monthly(List<Map<String, Object>> groups, List<String> months, String k, Sub sub) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String month : months) out.put(month, 0L);
        for (Map<String, Object> g : groups) {
            if (sub != null && sub.col() != null && !sub.val().equals(String.valueOf(g.get(sub.col())))) continue;
            String month = monthOf(g);
            out.put(month, Num.l(out.get(month)) + Num.l(g.get(k)));
        }
        return out;
    }

    /** 3.0's sub-rows under code 3.3 (3.3 is 3.0 while 3.1 and 3.2 have no logic). */
    private static List<Map<String, Object>> recode(List<Map<String, Object>> rows, String from, String to) {
        if (rows == null) return null;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> c = new LinkedHashMap<>(r);
            c.put("code", String.valueOf(r.get("code")).replaceFirst("^" + java.util.regex.Pattern.quote(from), to));
            out.add(c);
        }
        return out;
    }

    private static String monthOf(Map<String, Object> g) {
        Object m = g.get("month");
        return m == null || String.valueOf(m).isBlank() ? NO_MONTH : String.valueOf(m);
    }

    /**
     * The month keys (yyyy-MM) of the response: every month from the start of the range (or the first month with
     * data) to its end (or the last month with data), so months with nobody show as 0.
     */
    static List<String> months(Filters F, List<Map<String, Object>> groups) {
        java.util.TreeSet<String> seen = new java.util.TreeSet<>();
        boolean noMonth = false;
        for (Map<String, Object> g : groups) {
            String m = monthOf(g);
            if (m.equals(NO_MONTH)) noMonth = true; else seen.add(m);
        }
        String start = F.from.length() >= 7 ? F.from.substring(0, 7) : seen.isEmpty() ? null : seen.first();
        String end = F.to.length() >= 7 ? F.to.substring(0, 7) : seen.isEmpty() ? null : seen.last();
        List<String> out = new ArrayList<>();
        if (start != null && end != null) {
            java.time.YearMonth s = java.time.YearMonth.parse(start);
            java.time.YearMonth e = java.time.YearMonth.parse(end);
            for (java.time.YearMonth y = s; !y.isAfter(e) && out.size() < 600; y = y.plusMonths(1)) out.add(y.toString());
        }
        for (String m : seen) if (!out.contains(m)) out.add(m);
        java.util.Collections.sort(out);
        if (noMonth) out.add(NO_MONTH);
        return out;
    }

    /**
     * {@link #counts} and the indicator sums per (month, sex, age) (each person once, in the month of their first
     * screening visit in the period, aged on their registration date) together, cached as one entry: {"counts": .., "rows": ..}. On
     * db_reporting both come from ONE statement (totals UNION ALL breakdown): a statement holds its tables until it
     * ends, so the nightly RENAME cannot fall between the two parts and the monthly values always sum to the total
     * of the same generation.
     */
    Map<String, Object> countsAndBreakdown(Filters F) {
        Map<String, Object> got = cache.filterMap("tb:indicators:all", F, () -> {
            Map<String, Object> fast = reporting.attempt("tb.indicators.all", () -> countsAndBreakdownReporting(F));
            if (fast != null) return fast;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("counts", NativeQueryRepository.checked("tb.indicators", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                List<Map<String, Object>> rows = db.iemr(sql(F, params), params);
                return rows.isEmpty() ? new LinkedHashMap<String, Object>() : rows.get(0);
            }));
            m.put("rows", NativeQueryRepository.checked("tb.indicators.breakdown", () -> {
                Map<String, Object> params = new LinkedHashMap<>();
                return db.iemr(breakdownSql(F, params), params);
            }));
            return m;
        });
        return got == null ? Map.of() : got;
    }

    /** {@link #countsAndBreakdown} on db_reporting: one statement, rows tagged T (the totals) or B (breakdown). */
    private Map<String, Object> countsAndBreakdownReporting(Filters F) {
        String asOf = reporting.asOf();
        Map<String, Object> params = new LinkedHashMap<>();
        String agg = aggSql(F, params);
        if (agg == null) params.clear();
        String totals = agg != null ? agg : reportingSql(F, params);
        // the breakdown's params are the same filter params (same names, same values)
        String breakdown = breakdownAggSql(F, params);
        if (breakdown == null) breakdown = breakdownReportingSql(F, params);
        String sql = "SELECT 'T' part, NULL month, NULL sex, NULL age, t.*\nFROM (\n" + totals + "\n) t\n"
                + "UNION ALL\n"
                + "SELECT 'B', b.*\nFROM (\n" + breakdown + "\n) b";
        Map<String, Object> counts = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : db.iemr(sql, params)) {
            Map<String, Object> row = new LinkedHashMap<>(r);
            Object part = row.remove("part");
            if ("T".equals(String.valueOf(part))) {
                row.remove("month");
                row.remove("sex");
                row.remove("age");
                counts = row;
            } else {
                rows.add(row);
            }
        }
        counts.put("reportingAsOf", asOf);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("counts", counts);
        m.put("rows", rows);
        return m;
    }

    /**
     * "SELECT month, sex, age, SUM(..) i1_0, ..." over per-person rows p (with visit, reg, gender, dob), s and c.
     * The age group is on the registration date (reg), as every dashboard age.
     */
    private static String breakdownSelect() {
        String g = "UPPER(IFNULL(p.gender, ''))";
        String sex = "CASE WHEN " + g + " LIKE 'M%' THEN 'M' WHEN " + g + " LIKE 'F%' THEN 'F' WHEN " + g
                + " LIKE 'T%' THEN 'T' ELSE 'U' END";
        String age = "CASE WHEN p.dob IS NULL THEN 'U' WHEN TIMESTAMPDIFF(YEAR, p.dob, COALESCE(p.reg, CURDATE())) <= 15 THEN 'Y' ELSE 'O' END";
        return "SELECT DATE_FORMAT(p.visit, '%Y-%m') month,\n       " + sex + " sex,\n       " + age + " age,\n       "
                + sumsSql().substring("SELECT ".length());
    }

    private static final String BREAKDOWN_GROUP = "\nGROUP BY 1, 2, 3";

    /** {@link #reportingSql} per (month, sex, age): sex and birth date from the person's mapping row. */
    String breakdownReportingSql(Filters F, Map<String, Object> params) {
        String where = reporting.mapWhere(F, "m", params) + " " + Reporting.regDate("m", F);
        // month: of the registration day when by registration date, else of the first screening (age: registration)
        String visit = Reporting.byRegistration(F) ? "MIN(m.created_date)" : "MIN(sc.visit_date)";
        return breakdownSelect()
                + "FROM (\n"
                + "  SELECT sc.ben_reg_id ben, MAX(sc.sym_yes) sym, MAX(sc.asym_yes) asym, MAX(sc.hist) hist,\n"
                + "         " + visit + " visit, MAX(m.created_date) reg, MAX(m.gender) gender, MAX(m.dob) dob\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "  JOIN " + reporting.table("tbmja_fact_ben_map") + " m ON m.ben_reg_id = sc.ben_reg_id\n"
                + "  WHERE 1 = 1 " + where + "\n"
                + "    " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  GROUP BY sc.ben_reg_id\n"
                + ") p\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " s ON s.ben_reg_id = p.ben\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " c ON c.ben_reg_id = p.ben"
                + BREAKDOWN_GROUP;
    }

    /**
     * {@link #breakdownReportingSql} as sums over tbmja_agg_person_day (null when it cannot answer F): each person on
     * their first screening day in the period, its month and their age on it; "p.x" (an answer in the period) is
     * their next such day being in the period. With no dates their first row, all their days; by registration date
     * that row of the people registered in the period, the month and age of their registration.
     */
    String breakdownAggSql(Filters F, Map<String, Object> params) {
        PersonDayRows pd = personDayRows(F, params);
        if (pd == null) return null;
        boolean dated = pd.dated();
        List<String> sums = new ArrayList<>();
        sums.add("COALESCE(SUM(a.people), 0) people");
        for (Indicator ind : INDICATORS) {
            if (ind.sql() == null) continue;
            String c = ind.sql();
            for (String k : List.of("sym", "asym", "hist")) {
                String in = dated
                        ? "(a." + k + "_next IS NOT NULL" + (F.to.isEmpty() ? "" : " AND a." + k + "_next < DATE_ADD(:to, INTERVAL 1 DAY)") + ")"
                        : "a.f_" + k + " = 1";
                c = c.replaceAll("\\bp\\." + k + "\\b", "(" + in + ")");
            }
            c = c.replaceAll("\\b[sc]\\.", "a.");
            sums.add("COALESCE(SUM(CASE WHEN " + c + " THEN a.people END), 0) " + key(ind.code()));
        }
        return "SELECT " + pd.month() + " month, a.sex sex, " + pd.age() + " age,\n       " + String.join(",\n       ", sums) + "\n"
                + pd.from()
                + BREAKDOWN_GROUP;
    }

    /**
     * The rows of tbmja_agg_person_day that count each person of {@link #reportingSql} once for F ({@code from}:
     * "FROM ... a WHERE ..."), with the month and age group of {@link #breakdownReportingSql} on them; null when the
     * table cannot answer F. {@code dated}: on the person's first day in the period (else their first row).
     */
    record PersonDayRows(String from, String month, String age, boolean dated) { }

    PersonDayRows personDayRows(Filters F, Map<String, Object> params) {
        String where = reporting.areaWhere(F, "a", params);
        if (where == null) return null;
        String table = "FROM " + reporting.table("tbmja_agg_person_day") + " a\nWHERE ";
        if (Reporting.byRegistration(F)) {
            return new PersonDayRows(table + "a.first = 1 " + GeoService.dateSql("a.reg_day", F) + " " + where,
                    "a.r_month", "a.r_age", false);
        }
        if (!F.from.isEmpty() || !F.to.isEmpty()) {
            return new PersonDayRows(table + firstInRange("a", F) + " " + where, "DATE_FORMAT(a.day, '%Y-%m')",
                    "CASE WHEN a.age_band = 9 THEN 'U' WHEN a.age_band <= 2 THEN 'Y' ELSE 'O' END", true);
        }
        // f_age_band: on the registration date, as breakdownSelect
        return new PersonDayRows(table + firstInRange("a", F) + " " + where, "a.f_month",
                "CASE WHEN a.f_age_band = 9 THEN 'U' WHEN a.f_age_band <= 2 THEN 'Y' ELSE 'O' END", false);
    }

    /** {@link #sql} per (month, sex, age): sex and birth date from the person's beneficiary details. */
    String breakdownSql(Filters F, Map<String, Object> params) {
        String D = db.identityDb();
        String sql = sql(F, params)
                .replace("         MAX(sr.history_check = 1) hist\n",
                        "         MAX(sr.history_check = 1) hist,\n"
                                + "         MIN(sr.visit_date) visit, MAX(mp.CreatedDate) reg, MAX(d.Gender) gender, MAX(d.DOB) dob\n")
                .replace(" AND ad.Deleted = 0\n",
                        " AND ad.Deleted = 0\n"
                                + "  LEFT JOIN " + D + ".i_beneficiarydetails d ON " + IdentityKeys.details(D, "d", "mp")
                                + " AND d.Deleted = 0\n");
        return breakdownSelect() + sql.substring(sumsSql().length()) + BREAKDOWN_GROUP;
    }

    private static String key(String code) {
        return "i" + code.replace('.', '_');
    }

    /** "SELECT COUNT(*) people, SUM(..) i1_0, ..." over per-person rows p, s (suspected), c (treatment). */
    private static String sumsSql() {
        List<String> sums = new ArrayList<>();
        sums.add("COUNT(*) people");
        for (Indicator ind : INDICATORS) {
            if (ind.sql() != null) sums.add("COALESCE(SUM(" + ind.sql() + "), 0) " + key(ind.code()));
        }
        return "SELECT " + String.join(",\n       ", sums) + "\n";
    }

    /**
     * Same counts from db_reporting: tbmja_fact_tb_screen rows in the period of people with a mapping row that
     * passes the filters (tbmja_fact_ben_map), and their flags from tbmja_fact_ben (aliased s and c as in {@link #sql}).
     */
    String reportingSql(Filters F, Map<String, Object> params) {
        String where = reporting.mapWhere(F, "m", params);
        return sumsSql()
                + "FROM (\n"
                + "  SELECT sc.ben_reg_id ben, MAX(sc.sym_yes) sym, MAX(sc.asym_yes) asym, MAX(sc.hist) hist\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "  WHERE EXISTS (SELECT 1 FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                + "                WHERE m.ben_reg_id = sc.ben_reg_id " + where + " " + Reporting.regDate("m", F) + ")\n"
                + "    " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  GROUP BY sc.ben_reg_id\n"
                + ") p\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " s ON s.ben_reg_id = p.ben\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " c ON c.ben_reg_id = p.ben";
    }

    /**
     * Each indicator as a sum over tbmja_agg_screen_day (kind 0 any screening day, 1 sympotomatic, 2 asymptomatic,
     * 3 history, 4 either symptom answer): {@link #reportingSql}'s per-person flags, where "p.x" is "has a day of
     * kind x in the period" and s / c are the person's columns. "p.sym OR s.xpres" splits into the presumptive
     * people plus the sympotomatic ones that are not.
     */
    static final Map<String, String> AGG = Map.ofEntries(
            Map.entry("people", "a.kind = 0"),
            Map.entry("1.0", "a.kind = 4"),
            Map.entry("1.1", "a.kind = 0 AND a.cxr = 1"),
            Map.entry("1.2", "(a.kind = 0 AND a.xpres = 1) OR (a.kind = 1 AND a.xpres = 0)"),
            Map.entry("1.3", "a.kind = 2 AND a.xpres = 1"),
            Map.entry("1.4", "a.kind = 0 AND a.tested = 1"),
            Map.entry("1.5", "a.kind = 0 AND a.tested = 1"),
            Map.entry("2.0", "a.kind = 0 AND a.pos = 1"),
            Map.entry("2.1", "a.kind = 2 AND a.xpres = 1 AND a.pos = 1"),
            Map.entry("2.2", "a.kind = 0 AND a.pos = 1"),
            Map.entry("3.0", "a.kind = 0 AND a.pos = 1 AND a.tx = 1"),
            Map.entry("3.4", "a.kind = 3 AND a.pos = 1 AND a.tx = 1"),
            Map.entry("4.0", "a.kind = 0 AND a.rif = 1"),
            Map.entry("4.1", "a.kind = 0 AND a.drtb = 1"),
            Map.entry("5.0", "a.kind = 0 AND a.drtb = 1 AND a.tx = 1"));

    /**
     * {@link #reportingSql} as sums over tbmja_agg_screen_day: each person once per kind, on the first day of
     * that kind in the period. Null when F needs the per-person tables (camp window).
     */
    String aggSql(Filters F, Map<String, Object> params) {
        AggFrom from = aggFrom(F, params);
        if (from == null) return null;
        List<String> sums = new ArrayList<>();
        sums.add("COALESCE(SUM(CASE WHEN " + from.cond(AGG.get("people"), "1") + " THEN a.people END), 0) people");
        for (Indicator ind : INDICATORS) {
            if (ind.sql() == null) continue;
            String c = AGG.get(ind.code());
            if (c == null) throw new IllegalStateException("no pre-computed sum for indicator " + ind.code());
            sums.add("COALESCE(SUM(CASE WHEN " + from.cond(c, ind.sql()) + " THEN a.people END), 0) " + key(ind.code()));
        }
        return "SELECT " + String.join(",\n       ", sums) + "\n" + from.sql();
    }

    /**
     * "FROM ... a WHERE ..." of the pre-computed rows {@link #reportingSql} sums, for F; null when F needs the
     * per-person tables. By registration date (byReg): tbmja_agg_area_reg, each person registered in the period
     * once, with their screening on any date. Else the people first in the period on tbmja_agg_screen_day, or on
     * tbmja_agg_area_screen with a camp-status limit.
     */
    AggFrom aggFrom(Filters F, Map<String, Object> params) {
        if (Reporting.byRegistration(F)) {
            String where = reporting.areaWhere(F, "a", params);
            if (where == null) return null;
            return new AggFrom("FROM " + reporting.table("tbmja_agg_area_reg") + " a\n"
                    + "WHERE 1 = 1 " + GeoService.dateSql("a.reg_day", F) + " " + where, true);
        }
        boolean camp = F.campWindows != null;
        String where = camp ? reporting.areaWhere(F, "a", params) : reporting.aggWhere(F, "a", params);
        if (where == null) return null;
        return new AggFrom("FROM " + reporting.table(camp ? "tbmja_agg_area_screen" : "tbmja_agg_screen_day") + " a\n"
                + "WHERE " + firstInRange("a", F) + " " + where, false);
    }

    /**
     * {@link #aggFrom}'s rows. {@link #cond} gives a count's condition on them: its {@link #AGG} form on a screening-day
     * table; on tbmja_agg_area_reg its per-person form ("p.sym OR s.xpres"), each person's flags being its columns,
     * for the people with a screening (any_scr), as {@link #reportingSql} keeps only those.
     */
    record AggFrom(String sql, boolean byReg) {
        String cond(String agg, String person) {
            return byReg ? "a.any_scr = 1 AND (" + person.replaceAll("\\b[psc]\\.", "a.") + ")" : agg;
        }
    }

    /**
     * The rows of a "first day of a kind" table that count each person once for [F.from, F.to]: the day in the
     * range whose previous day of the kind is before from (or none); with no dates, the person's first row.
     */
    public static String firstInRange(String a, Filters F) {
        if (F.from.isEmpty() && F.to.isEmpty()) return a + ".first = 1";
        String prev = F.from.isEmpty() ? a + ".prev_day IS NULL" : "(" + a + ".prev_day IS NULL OR " + a + ".prev_day < :from)";
        return prev + " " + GeoService.dateSql(a + ".day", F);
    }

    /** One query: per-person flags from the three tables, then one SUM per indicator. */
    String sql(Filters F, Map<String, Object> params) {
        String I = db.iemrDb();
        String D = db.identityDb();
        SqlPart place = geo.permFilterSql(F, "ad");
        params.putAll(place.params());
        String dates = GeoService.dateSql("sr.visit_date", F);
        return sumsSql()
                + "FROM (\n"
                + "  SELECT sr.ben_reg_id ben,\n"
                + "         MAX(sr.sympotomatic = 'Yes') sym,\n"
                + "         MAX(sr.asymptomatic = 'Yes') asym,\n"
                + "         MAX(sr.history_check = 1) hist\n"
                + "  FROM " + I + ".tb_screening sr\n"
                + "  JOIN " + D + ".i_beneficiarymapping mp ON mp.BenRegId = sr.ben_reg_id AND mp.Deleted = 0\n"
                + "  JOIN " + D + ".i_beneficiaryaddress ad ON " + IdentityKeys.address(D, "ad", "mp") + " AND ad.Deleted = 0\n"
                + "  WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL\n"
                + "    " + dates + "\n"
                + "    " + place.sql() + "\n"
                + "  GROUP BY sr.ben_reg_id\n"
                + ") p\n"
                + "LEFT JOIN (\n"
                + "  SELECT sp.benRegID ben,\n"
                + "         MAX(sp.chest_xray_result IS NOT NULL) cxr,\n"
                + "         MAX(sp.chest_xray_result IN ('TB Presumptive', 'Positive')) xpres,\n"
                + "         MAX(sp.sputum_test_result IS NOT NULL) tested,\n"
                + "         MAX(sp.sputum_test_result = 'TB Positive') pos,\n"
                + "         MAX(sp.sputum_test_result = 'TB Positive' AND sp.mdr_rif_result IS NOT NULL) rif,\n"
                + "         MAX(sp.is_drtb_confirmed = 1) drtb\n"
                + "  FROM " + I + ".tb_suspected sp\n"
                + "  WHERE sp.benRegID IS NOT NULL\n"
                + "  GROUP BY sp.benRegID\n"
                + ") s ON s.ben = p.ben\n"
                + "LEFT JOIN (\n"
                + "  SELECT cs.benRegID ben, MAX(cs.treatment_start_date IS NOT NULL) tx\n"
                + "  FROM " + I + ".tb_confirmed_cases cs\n"
                + "  WHERE cs.benRegID IS NOT NULL\n"
                + "  GROUP BY cs.benRegID\n"
                + ") c ON c.ben = p.ben";
    }
}
