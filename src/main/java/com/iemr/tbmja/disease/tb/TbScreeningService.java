package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.dto.SqlPart;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.IdentityKeys;
import com.iemr.tbmja.support.Limits;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TB data access for {@link TbDiseaseProgram}. Port of services/screening.js: screening coverage, outcomes, breakdowns, beneficiary list and
 * the beneficiary profile card. SQL is kept verbatim; {@code ${I}} / {@code ${D}} and other
 * {@code ${name}} slots are filled by {@link #tpl(String, Object...)}.
 */
@Service
public class TbScreeningService {

    /** Prefix for this programme's Redis tile keys, so another disease never reads TB numbers. */
    private static final String CACHE_NS = "tb:";
    private static final String NA = "Not available";
    private static final Pattern TPL = Pattern.compile("\\$\\{(\\w+)}");
    private static final Pattern CTRL = Pattern.compile("[\\x00-\\x08]");
    private static final Pattern JS_DEC = Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?");
    private static final Pattern JS_HEX = Pattern.compile("0[xX][0-9a-fA-F]+");
    private static final Pattern PENDING = Pattern.compile("pending|in_progress|not available yet", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP = Pattern.compile("^https?://", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATA_IMG = Pattern.compile("^data:image/", Pattern.CASE_INSENSITIVE);
    private static final Pattern LGBTQ = Pattern.compile("^lgbtq", Pattern.CASE_INSENSITIVE);
    private static final TypeReference<List<Map<String, Object>>> LIST = new TypeReference<>() { };
    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final DateTimeFormatter ISO_JS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter JS_DATE_STR =
            DateTimeFormatter.ofPattern("EEE MMM dd yyyy HH:mm:ss 'GMT'xx '(India Standard Time)'", Locale.ENGLISH);
    /** JS {@code undefined} (property missing), distinct from JSON null. */
    private static final Object UNDEF = new Object();

    private final NativeQueryRepository db;
    private final GeoService geoService;
    private final DashCache cache;
    private final Reporting reporting;
    /** Sheet formulas ("Logic and Formulas.xlsx"); built here so the outcome tiles share them. */
    private final TbIndicatorService indicators;

    public TbScreeningService(NativeQueryRepository db, GeoService geoService, DashCache cache) {
        this(db, geoService, cache, Reporting.off());
    }

    @Autowired
    public TbScreeningService(NativeQueryRepository db, GeoService geoService, DashCache cache, Reporting reporting) {
        this.db = db;
        this.geoService = geoService;
        this.cache = cache;
        this.reporting = reporting;
        this.indicators = new TbIndicatorService(db, geoService, cache, reporting);
    }

    // ------------------------------------------------------------------ SQL helpers

    /** Fills ${I}, ${D} and the given ${key} slots in one pass (inserted text is not rescanned). */
    private String tpl(String s, Object... kv) {
        Map<String, String> vals = new HashMap<>();
        vals.put("I", db.iemrDb());
        String idDb = db.identityDb();
        vals.put("D", idDb);
        // mapping -> its own address / details row (see IdentityKeys)
        vals.put("ADDR_MP", IdentityKeys.address(idDb, "ad", "mp"));
        vals.put("ADDR_M", IdentityKeys.address(idDb, "ad", "m"));
        vals.put("ADDR_A_M", IdentityKeys.address(idDb, "a", "m"));
        vals.put("DET_MP", IdentityKeys.details(idDb, "d", "mp"));
        vals.put("DET_M", IdentityKeys.details(idDb, "d", "m"));
        vals.put("DET2_M", IdentityKeys.details(idDb, "d2", "m"));
        for (int i = 0; i + 1 < kv.length; i += 2) vals.put(String.valueOf(kv[i]), kv[i + 1] == null ? "" : String.valueOf(kv[i + 1]));
        Matcher m = TPL.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = vals.get(m.group(1));
            if (v == null) throw new IllegalStateException("sql template key " + m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static Map<String, Object> params(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }


    private static Map<String, Object> first(List<Map<String, Object>> rows) {
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        return o instanceof List<?> ? (List<Object>) o : null;
    }

    private static Object get(Map<String, ?> m, String k) {
        return m == null ? null : m.get(k);
    }

    /** Case-sensitive copy of a row (JS row objects are case-sensitive). */
    private static Map<String, Object> cs(Map<String, Object> row) {
        return row == null ? null : new LinkedHashMap<>(row);
    }

    private long count(String sql, Map<String, ?> params) {
        try {
            List<Map<String, Object>> rows = db.iemr(sql, params);
            return Num.l(or(get(first(rows), "n"), 0));
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("screening.count", err);
        }
    }

    private String permJoin(String benCol) {
        return tpl("""
                INNER JOIN ${D}.i_beneficiarymapping mp
                      ON mp.BenRegId = ${benCol}
                     AND mp.BenRegId IS NOT NULL
                     AND mp.Deleted = 0
                    INNER JOIN ${D}.i_beneficiaryaddress ad
                      ON ${ADDR_MP}
                     AND ad.Deleted = 0""", "benCol", benCol);
    }

    private String detailsFromMap() {
        return tpl("""
                LEFT JOIN ${D}.i_beneficiarydetails d
                      ON ${DET_MP}
                     AND d.Deleted = 0""");
    }

    private SqlPart personFilter(Filters F) {
        return personFilter(F, "ad", "mp.CreatedDate");
    }

    private SqlPart personFilter(Filters F, String alias, String dateCol) {
        SqlPart geo = geoService.permFilterSql(F, alias);
        return new SqlPart(geo.sql() + " " + GeoService.dateSql(dateCol, F), geo.params(), geo.joinSql());
    }

    private String reachedIdsSql() {
        return tpl("""
                SELECT ben_reg_id FROM ${I}.tb_screening
                      WHERE deleted = 0 AND ben_reg_id IS NOT NULL
                    UNION
                    SELECT BeneficiaryRegID FROM ${I}.t_benvisitdetail
                      WHERE (Deleted = 0 OR Deleted IS NULL)
                        AND BeneficiaryRegID IS NOT NULL
                        AND LOWER(IFNULL(VisitCategory,'')) LIKE '%stop%tb%'""");
    }

    private String screeningHitJoin(String benCol) {
        return "LEFT JOIN (" + reachedIdsSql() + ") scr ON scr.ben_reg_id = " + benCol;
    }

    private record RegScope(SqlPart geo, String fromSql, String whereSql, String fromWhere) { }

    private RegScope registerScope(Filters F, String details) {
        SqlPart geo = personFilter(F, "ad", "m.CreatedDate");
        String detailsJoin = "inner".equals(details)
                ? tpl("""
                INNER JOIN ${D}.i_beneficiarydetails d
                         ON ${DET_M} AND d.Deleted = 0""")
                : tpl("""
                LEFT JOIN ${D}.i_beneficiarydetails d
                         ON ${DET_M} AND d.Deleted = 0""");
        String fromSql = tpl("""
                FROM ${D}.i_beneficiarymapping m
                       INNER JOIN ${D}.i_beneficiaryaddress ad
                         ON ${ADDR_M} AND ad.Deleted = 0
                       ${geoJoin}
                       ${detailsJoin}""", "geoJoin", geo.joinSql(), "detailsJoin", detailsJoin);
        String whereSql = tpl("""
                WHERE m.Deleted = 0
                         AND m.BenRegId IS NOT NULL
                         ${geoSql}""", "geoSql", geo.sql());
        return new RegScope(geo, fromSql, whereSql, fromSql + " " + whereSql);
    }

    private RegScope beneficiaryScope(Filters F) {
        return registerScope(F, "left");
    }

    /** STOP-TB registration "Reproductive status" (i_beneficiarydetails_rmnch.reproductiveStatusId): 1 / 2, else null. */
    private static String registrationPregnancy(Map<String, Object> details) {
        Object v = get(details, "rmnchReproductiveStatusId");
        if (v == null) return null;
        // Same rule as the matrix: only women count (a few registrations are male + "pregnant").
        if (!jsStr(or(get(details, "Gender"), "")).trim().toUpperCase(Locale.ROOT).startsWith("F")) return null;
        int id = Num.i(v);
        return id == 1 ? "Pregnant" : id == 2 ? "Not pregnant" : null;
    }

    private String pregnantExists(String benCol) {
        return tpl("""
                (
                    EXISTS (
                      SELECT 1 FROM ${I}.t_pregnant_woman_register p
                      INNER JOIN ${D}.m_beneficiaryregidmapping rm ON rm.BeneficiaryID = p.ben_id
                      WHERE rm.BenRegId = ${benCol} AND p.is_active = 1
                    ) OR EXISTS (
                      SELECT 1 FROM ${D}.i_beneficiarydetails_rmnch r
                      WHERE r.BeneficiaryRegID = ${benCol} AND r.reproductiveStatusId = 1
                    ) OR EXISTS (
                      SELECT 1 FROM ${I}.t_benvisitdetail v
                      WHERE v.BeneficiaryRegID = ${benCol}
                        AND (v.Deleted = 0 OR v.Deleted IS NULL)
                        AND (
                          LOWER(TRIM(IFNULL(v.PregnancyStatus,''))) IN ('yes','y','pregnant','positive','1')
                          OR LOWER(IFNULL(v.PregnancyStatus,'')) LIKE '%pregnan%'
                        )
                    )
                  )""", "benCol", benCol);
    }

    private String suspectedFlagsJoin(String benCol) {
        String alias = "x";
        return tpl("""
                LEFT JOIN (
                      SELECT benRegID,
                        MAX(CASE WHEN is_chest_xray_done = 1 THEN 1 ELSE 0 END) cxr,
                        MAX(CASE WHEN is_sputum_collected = 1 THEN 1 ELSE 0 END) sputum,
                        MAX(CASE WHEN sputum_test_result IS NOT NULL AND TRIM(sputum_test_result) != '' THEN 1 ELSE 0 END) tn,
                        MAX(CASE WHEN sputum_test_result = 'TB Positive' THEN 1 ELSE 0 END) tb,
                        MAX(CASE WHEN chest_xray_result IN ('Abnormal but not TB Presumptive','TB Presumptive') THEN 1 ELSE 0 END) abnormalXray,
                        MAX(CASE WHEN is_drtb_confirmed = 1 THEN 1 ELSE 0 END) drtb,
                        MAX(CASE WHEN mdr_rif_result IS NOT NULL AND TRIM(mdr_rif_result) != '' THEN 1 ELSE 0 END) rif
                      FROM ${I}.tb_suspected
                      WHERE benRegID IS NOT NULL
                      GROUP BY benRegID
                    ) ${alias} ON ${alias}.benRegID = ${benCol}""", "alias", alias, "benCol", benCol);
    }

    // ------------------------------------------------------------------ coverage / outcomes

    public Map<String, Object> coverageCounts(Filters F) {
        return cache.filterMap(CACHE_NS + "coverage", F, () -> computeCoverageCounts(F));
    }

    private Map<String, Object> computeCoverageCounts(Filters F) {
        Map<String, Object> fast = reporting.attempt("coverageCounts.agg", () -> {
            Map<String, Object> p = new LinkedHashMap<>();
            String from = regAggFrom(F, p);
            if (from == null) return null;
            Map<String, Object> row = first(db.iemr("SELECT COALESCE(SUM(a.people), 0) registered,\n"
                    + "       COALESCE(SUM(CASE WHEN a.reached = 1 THEN a.people END), 0) screened,\n"
                    + "       COALESCE(SUM(CASE WHEN a.reached = 0 THEN a.people END), 0) pending\n" + from, p));
            return params(
                    "registered", Num.l(get(row, "registered")),
                    "screened", Num.l(get(row, "screened")),
                    "pending", Num.l(get(row, "pending")));
        });
        if (fast == null) fast = reporting.attempt("coverageCounts", () -> {
            Map<String, Object> p = new LinkedHashMap<>();
            String where = reporting.mapWhere(F, "m", p);
            Map<String, Object> row = first(db.iemr(
                    "SELECT COUNT(DISTINCT m.ben_reg_id) registered,\n"
                            + "       COUNT(DISTINCT CASE WHEN b.reached = 1 THEN m.ben_reg_id END) screened,\n"
                            + "       COUNT(DISTINCT CASE WHEN COALESCE(b.reached, 0) = 0 THEN m.ben_reg_id END) pending\n"
                            + "FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                            + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " b ON b.ben_reg_id = m.ben_reg_id\n"
                            + "WHERE 1 = 1 " + where + " " + GeoService.dateSql("m.created_date", F), p));
            return params(
                    "registered", Num.l(get(row, "registered")),
                    "screened", Num.l(get(row, "screened")),
                    "pending", Num.l(get(row, "pending")));
        });
        if (fast != null) return fast;
        SqlPart geo = personFilter(F);
        Map<String, Object> empty = params("registered", 0L, "screened", 0L, "pending", 0L);
        try {
            Map<String, Object> row = first(db.iemr(tpl("""
                    SELECT
                             COUNT(DISTINCT mp.BenRegId) registered,
                             COUNT(DISTINCT CASE WHEN scr.ben_reg_id IS NOT NULL THEN mp.BenRegId END) screened,
                             COUNT(DISTINCT CASE WHEN scr.ben_reg_id IS NULL THEN mp.BenRegId END) pending
                           FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           ${hit}
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             ${geoSql}""",
                    "geoJoin", geo.joinSql(), "hit", screeningHitJoin("mp.BenRegId"), "geoSql", geo.sql()), geo.params()));
            return params(
                    "registered", Num.l(get(row, "registered")),
                    "screened", Num.l(get(row, "screened")),
                    "pending", Num.l(get(row, "pending")));
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("coverageCounts", err);
        }
    }

    /**
     * Screening outcome tiles, counted with the formulas of "Logic and Formulas.xlsx"
     * ({@link TbIndicatorService}): people screened in the period whose address village is in the
     * area. Keys kept from the earlier tiles; each now maps to one sheet indicator.
     */
    static Map<String, Object> shapeOutcomes(Map<String, Object> c) {
        long screened = Num.l(get(c, "i1_0"));
        long presumptive = Num.l(get(c, "i1_2"));
        long tbDetected = Num.l(get(c, "i2_0"));
        return params(
                "screened", screened,                          // 1.0
                "cxr", Num.l(get(c, "i1_1")),                  // 1.1 screened with CXR
                "presumptive", presumptive,                    // 1.2
                "abnormalXray", Num.l(get(c, "i1_3")),         // 1.3 presumptive on CXR, no symptoms
                "sputum", Num.l(get(c, "i1_4")),               // 1.4 presumptive who got a diagnostic test
                "truenat", Num.l(get(c, "i1_5")),              // 1.5 rapid molecular test
                "tbDetected", tbDetected,                      // 2.0
                "asymptomaticTb", Num.l(get(c, "i2_1")),       // 2.1
                "conf", Num.l(get(c, "i2_2")),                 // 2.2 bacteriologically confirmed
                "tbDx", tbDetected,                            // 2.0
                "treated", Num.l(get(c, "i3_0")),              // 3.0
                "newRelapseTreated", Num.l(get(c, "i3_4")),    // 3.4
                "rif", Num.l(get(c, "i4_0")),                  // 4.0 Rifampicin resistance tested
                "drtb", Num.l(get(c, "i4_1")),                 // 4.1 RR/MDR-TB diagnosed
                "drtbTreated", Num.l(get(c, "i5_0")),          // 5.0
                "cxrEligible", screened,
                "tnEligible", presumptive);
    }

    /** Re-applies the camp-status limit to the previous period's dates (null in tests: then no change with a camp limit). */
    private CampService camps;

    @Autowired(required = false)
    void setCampService(CampService camps) {
        this.camps = camps;
    }

    /** The outcome tiles: the sheet's counts, sputum collected, change on the previous period and TB found by type. */
    public Map<String, Object> screeningOutcomes(Filters F) {
        Map<String, Object> current = shapeOutcomes(indicators.counts(F));
        // households enumerated in the area and period: the same number as /households total
        current.put("households", Num.l(householdBreakdown(F, false, 0).get("total")));
        Map<String, Object> out = new LinkedHashMap<>(current);
        out.put("sputumCollected", indicators.sputumCollected(F));
        Filters prev = previousPeriod(F, LocalDate.now(Fmt.IST));
        if (prev != null && F.campWindows != null) {
            if (camps == null) prev = null;
            else {
                prev.campWindows = null;
                prev = camps.applyCampFilters(prev);
            }
        }
        Map<String, Object> before = null;
        if (prev != null) {
            before = shapeOutcomes(indicators.counts(prev));
            before.put("households", Num.l(householdBreakdown(prev, false, 0).get("total")));
        }
        out.put("change", change(current, before));
        out.put("tbFound", params(
                "bacteriologicallyConfirmed", current.get("conf"),   // 2.2
                "rifampicinResistant", current.get("drtb"),          // 4.1 RR/MDR-TB diagnosed
                // drug-sensitive: bacteriologically confirmed less RR/MDR-TB (never below 0)
                "drugSensitive", Math.max(0L, Num.l(current.get("conf")) - Num.l(current.get("drtb"))),
                "clinicallyDiagnosed", null));                       // 3.1: no rule in the sheet yet
        return out;
    }

    /** The outcome keys compared with the previous period. */
    static final List<String> CHANGE_KEYS = List.of("screened", "cxr", "presumptive", "tbDetected", "treated", "households");

    /**
     * The same filters over the same number of days just before the range (to empty = up to today). Null with no
     * start date (dates=all).
     */
    static Filters previousPeriod(Filters F, LocalDate today) {
        if (F.from.isEmpty()) return null;
        LocalDate from = LocalDate.parse(F.from);
        LocalDate to = F.to.isEmpty() ? today : LocalDate.parse(F.to);
        long days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        if (days < 1) return null;
        Filters prev = F.copy();
        prev.to = from.minusDays(1).toString();
        prev.from = from.minusDays(days).toString();
        prev.defaultDates = false;
        return prev;
    }

    /** (current - previous) / previous x 100, 1 decimal, per {@link #CHANGE_KEYS}; null with no previous count. */
    static Map<String, Object> change(Map<String, Object> current, Map<String, Object> previous) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : CHANGE_KEYS) {
            long before = previous == null ? 0 : Num.l(previous.get(k));
            long now = Num.l(current.get(k));
            out.put(k, before == 0 ? null : Math.round((now - before) * 1000.0 / before) / 10.0);
        }
        return out;
    }

    private static String numIn(Object n) {
        double x = toNum(n);
        return Fmt.fmt(Double.isNaN(x) ? 0d : x);
    }

    private static Double pctOf(Object a, Object b) {
        if (!truthy(b)) return null;
        return Math.round((toNum(or(a, 0)) / toNum(b)) * 1000) / 10.0;
    }

    // ------------------------------------------------------------------ dashboard analysis

    public Map<String, Object> dashboardAnalysis(Filters F) {
        return cache.filterMap(CACHE_NS + "analysis", F, () -> computeDashboardAnalysis(F));
    }

    private static Map<String, Object> pie(String id, String title, String sub, List<Map<String, Object>> slices) {
        return params("id", id, "title", title, "sub", sub, "slices", slices);
    }

    private static Map<String, Object> slice(String l, long n, String tone) {
        return params("l", l, "n", n, "tone", tone);
    }

    /**
     * One insight card: {@code k} title, {@code v} headline value, {@code tone} colour hint, {@code d} what the
     * value means in plain words for this filter, {@code info} how the value is worked out (for an info tooltip).
     */
    private static Map<String, Object> insight(String k, String v, String tone, String d, String info) {
        return params("k", k, "v", v, "tone", tone, "d", d, "info", info);
    }

    private Map<String, Object> computeDashboardAnalysis(Filters F) {
        List<Map<String, Object>> emptyPies = List.of(
                pie("cover", "Screening coverage", "Registered = screened + pending", new ArrayList<>()),
                pie("sex", "Screened by sex", "Matched to identity where possible", new ArrayList<>()),
                pie("path", "Diagnostic pathway", "Exclusive stage among screened people", new ArrayList<>()),
                pie("sym", "Symptom status", "Presumptive flag on screening", new ArrayList<>()));

        try {
            List<Object> all = Par.all(() -> screeningOutcomes(F), () -> unscreenedPopulation(F), () -> analysisSliceRow(F));
            Map<String, Object> outcomes = asMap(all.get(0));
            Map<String, Object> pendingFacts = asMap(all.get(1));
            Map<String, Object> slice = asMap(all.get(2));

            long cRegistered = Num.l(get(pendingFacts, "enumerated"));
            long cScreened = Num.l(get(pendingFacts, "reached"));
            long cPending = Num.l(get(pendingFacts, "total"));
            long sScreened = Num.l(get(slice, "screened"));
            long visitOnly = Math.max(0, cScreened - sScreened);
            long notRecorded = Math.max(0, sScreened - Num.l(get(slice, "symptomatic")) - Num.l(get(slice, "asymptomatic"))) + visitOnly;

            List<Map<String, Object>> pies = List.of(
                    pie("cover", "Screening coverage", "Registered = screened + pending", List.of(
                            slice("Screened", cScreened, "good"),
                            slice("Pending screening", cPending, "warn"))),
                    pie("sex", "Screened by sex", "Matched to identity where possible", List.of(
                            slice("Male", Num.l(get(slice, "male")), "info"),
                            slice("Female", Num.l(get(slice, "female")), "accent"),
                            slice("Transgender", Num.l(get(slice, "trans")), "good"),
                            slice("Unknown", Num.l(get(slice, "sexUnknown")) + visitOnly, "faint"))),
                    pie("path", "Diagnostic pathway", "Exclusive stage among screened people · tb_suspected", List.of(
                            slice("Screened only", Num.l(get(slice, "screenedOnly")) + visitOnly, "accent"),
                            slice("X-ray only", Num.l(get(slice, "cxrOnly")), "info"),
                            slice("Truenat, not TB", Num.l(get(slice, "tnNoTb")), "warn"),
                            slice("TB detected", Num.l(get(slice, "tb")), "crit"))),
                    pie("sym", "Symptom status", "Presumptive flag on screening", List.of(
                            slice("Symptomatic", Num.l(get(slice, "symptomatic")), "warn"),
                            slice("No symptoms", Num.l(get(slice, "asymptomatic")), "good"),
                            slice("Not recorded", notRecorded, "faint"))));

            Double coverPct = pctOf(cScreened, cRegistered);
            Double presumPct = pctOf(get(outcomes, "presumptive"), get(outcomes, "screened"));
            Double cxrPct = pctOf(get(outcomes, "cxr"), get(outcomes, "cxrEligible"));
            Double yieldPct = pctOf(get(outcomes, "tbDx"), get(outcomes, "truenat"));
            String[] ageOrder = {"0–15 yrs", "16–30 yrs", "31–60 yrs", "Over 60 yrs"};
            String[] ageCols = {"age0", "age16", "age31", "age60"};
            long unknownAge = Num.l(get(slice, "ageUnknown"));
            // Stable sort descending by n, take the first: the earliest max wins ties.
            String topL = null;
            long topN = 0;
            for (int i = 0; i < ageOrder.length; i++) {
                long n = Num.l(get(slice, ageCols[i]));
                if (topL == null || n > topN) {
                    topL = ageOrder[i];
                    topN = n;
                }
            }

            String ageD;
            if (topN != 0) {
                ageD = numIn(topN) + " screened people with a date of birth are in " + topL + "."
                        + (unknownAge != 0 ? " " + numIn(unknownAge) + " have no date of birth on identity." : "");
            } else if (unknownAge != 0) {
                ageD = numIn(unknownAge) + " screened people have no date of birth on identity.";
            } else {
                ageD = "Age is missing on identity records for this filter.";
            }

            String screenedN = numIn(get(outcomes, "screened"));
            String presumN = numIn(get(outcomes, "presumptive"));
            String cxrN = numIn(get(outcomes, "cxr"));
            String truenatN = numIn(get(outcomes, "truenat"));
            String tbN = numIn(get(outcomes, "tbDx"));
            String children15 = numIn(get(pendingFacts, "children15"));

            List<Map<String, Object>> insights = List.of(
                    insight("Population coverage",
                            coverPct == null ? NA : numStr(coverPct) + "%",
                            coverPct == null ? "faint" : coverPct >= 70 ? "good" : coverPct >= 40 ? "info" : "warn",
                            coverPct == null
                                    ? "No registered people found for the selected filters."
                                    : numIn(cScreened) + " of " + numIn(cRegistered) + " registered people have been screened for TB; "
                                            + numIn(cPending) + " are still waiting to be screened.",
                            "Screened people ÷ registered people × 100. Registered people = people screened + people pending screening."),
                    insight("Presumptive yield",
                            presumPct == null ? NA : numStr(presumPct) + "%",
                            presumPct == null ? "faint" : "info",
                            presumPct == null
                                    ? "No one has been screened for the selected filters."
                                    : presumN + " of " + screenedN + " screened people were found to be presumptive TB.",
                            "Presumptive TB people ÷ screened people × 100. A person is presumptive TB when they report TB symptoms "
                                    + "or their chest X-ray is suggestive of TB."),
                    insight("CXR completion",
                            cxrPct == null ? NA : numStr(cxrPct) + "%",
                            cxrPct == null ? "faint" : cxrPct >= 80 ? "good" : cxrPct >= 50 ? "info" : "warn",
                            cxrPct == null
                                    ? "No one has been screened for the selected filters."
                                    : cxrN + " of " + screenedN + " screened people have a chest X-ray result.",
                            "People with a chest X-ray result ÷ screened people × 100."),
                    insight("Truenat positivity",
                            yieldPct == null ? NA : numStr(yieldPct) + "%",
                            yieldPct == null ? "faint" : "crit",
                            yieldPct == null
                                    ? "No Truenat tests have been done for the selected filters."
                                    : tbN + " of " + truenatN + " people tested with Truenat were found TB positive.",
                            "People with a 'TB Positive' Truenat result ÷ people with a Truenat test result × 100."),
                    insight("Largest age group",
                            topN != 0 ? topL : NA,
                            "accent",
                            ageD,
                            "The age band (0–15, 16–30, 31–60, over 60 years) with the most screened people. "
                                    + "Age is taken from the date of birth on the identity record."),
                    insight("Pending children ≤15",
                            children15,
                            truthy(get(pendingFacts, "children15")) ? "warn" : "good",
                            children15 + " children aged 15 years or under are registered but not yet screened.",
                            "Count of registered people aged 15 years or under who have not been screened yet."));

            return params("pies", pies, "insights", insights);
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("dashboardAnalysis", err);
        }
    }

    /** Slice counts over rows p (sex, band, flags), each weighing {@code w}: 1 per person, or p.people. */
    private static String analysisSums(String w) {
        String[][] cols = {{"1 = 1", "screened"}, {"p.sex = 'M'", "male"}, {"p.sex = 'F'", "female"}, {"p.sex = 'T'", "trans"},
                {"p.sex = 'U'", "sexUnknown"}, {"p.band IN (0, 1, 2)", "age0"}, {"p.band = 3", "age16"}, {"p.band = 4", "age31"},
                {"p.band = 5", "age60"}, {"p.band = 9", "ageUnknown"}, {"p.tb = 1", "tb"}, {"p.tb = 0 AND p.tn = 1", "tnNoTb"},
                {"p.tb = 0 AND p.tn = 0 AND p.cxr = 1", "cxrOnly"}, {"p.tb = 0 AND p.tn = 0 AND p.cxr = 0", "screenedOnly"},
                {"p.symP = 1", "symptomatic"}, {"p.symN = 1", "asymptomatic"}};
        List<String> sums = new ArrayList<>();
        for (String[] c : cols) sums.add("COALESCE(SUM(CASE WHEN " + c[0] + " THEN " + w + " ELSE 0 END), 0) " + c[1]);
        return "SELECT " + String.join(",\n       ", sums) + "\n";
    }

    /** Sex code (M, F, T, U) of a gender column, as ReportingEtlSql's tbmja_stg_ben_agg.sex. */
    private static String sexCode(String g) {
        String u = "UPPER(IFNULL(" + g + ", ''))";
        return "CASE WHEN " + u + " LIKE 'M%' THEN 'M' WHEN " + u + " LIKE 'F%' THEN 'F' WHEN " + u + " LIKE 'T%' THEN 'T' ELSE 'U' END";
    }

    /**
     * The analysis pies' slice: people with a live screening row, each once, aged at their first screening.
     * From db_reporting's SUMs when it can, else per person from db_reporting, else live.
     */
    private Map<String, Object> analysisSliceRow(Filters F) {
        Map<String, Object> agg = reporting.attempt("analysis.slice.agg", () -> analysisSliceAgg(F));
        if (agg != null) return agg;
        Map<String, Object> fast = reporting.attempt("analysis.slice", () -> analysisSliceReporting(F));
        if (fast != null) return fast;
        SqlPart scrGeo = personFilter(F);
        String symP = "s.sympotomatic IS NOT NULL AND s.sympotomatic != '' AND LOWER(s.sympotomatic) NOT IN ('no','n','0')";
        String sql = tpl("""
                ${sums}
                FROM (
                  SELECT s.ben_reg_id,
                         ${sex} sex,
                         ${band} band,
                         MAX(IFNULL(x.tb, 0)) tb, MAX(IFNULL(x.tn, 0)) tn, MAX(IFNULL(x.cxr, 0)) cxr,
                         MAX(CASE WHEN ${symP} THEN 1 ELSE 0 END) symP,
                         MAX(CASE WHEN LOWER(IFNULL(s.sympotomatic,'')) IN ('no','n','0') THEN 1 ELSE 0 END) symN
                  FROM ${I}.tb_screening s
                  ${permJoin}
                  ${geoJoin}
                  ${details}
                  ${flags}
                  WHERE s.deleted = 0 AND s.ben_reg_id IS NOT NULL ${geoSql}
                  GROUP BY s.ben_reg_id
                ) p""",
                "sums", analysisSums("1"), "sex", sexCode("MAX(d.Gender)"),
                "band", com.iemr.tbmja.reporting.Reporting.ageBand("MAX(d.DOB)", "COALESCE(MAX(mp.CreatedDate), CURDATE())"),
                "symP", symP, "permJoin", permJoin("s.ben_reg_id"), "geoJoin", scrGeo.joinSql(),
                "details", detailsFromMap(), "flags", suspectedFlagsJoin("s.ben_reg_id"), "geoSql", scrGeo.sql());
        Map<String, Object> row = first(NativeQueryRepository.checked("analysis.slice", () -> db.iemr(sql, scrGeo.params())));
        return row != null ? row : new LinkedHashMap<>();
    }

    /**
     * {@link #analysisSliceRow} per person from db_reporting: live screening rows (tbmja_fact_tb_screen.del0) of
     * the people whose mapping row passes the filters (registration date in the period), tb_suspected flags
     * from tbmja_fact_ben.
     */
    private Map<String, Object> analysisSliceReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String where = reporting.mapWhere(F, "m", p);
        String sql = tpl("""
                ${sums}
                FROM (
                  SELECT s.ben_reg_id,
                         ${sex} sex,
                         ${band} band,
                         IFNULL(MAX(x.pos), 0) tb, IFNULL(MAX(x.a_tn), 0) tn, IFNULL(MAX(x.a_cxr), 0) cxr,
                         MAX(s.sym_present) symP, MAX(s.sym_no) symN
                  FROM ${screen} s
                  JOIN ${map} m ON m.ben_reg_id = s.ben_reg_id
                  LEFT JOIN ${ben} x ON x.ben_reg_id = s.ben_reg_id
                  WHERE s.del0 = 1 ${where} ${dates}
                  GROUP BY s.ben_reg_id
                ) p""",
                "sums", analysisSums("1"), "sex", sexCode("MAX(m.gender)"),
                "band", com.iemr.tbmja.reporting.Reporting.ageBand("MAX(m.dob)", "COALESCE(MAX(m.created_date), CURDATE())"),
                "screen", reporting.table("tbmja_fact_tb_screen"),
                "map", reporting.table("tbmja_fact_ben_map"), "ben", reporting.table("tbmja_fact_ben"),
                // dateBasis=screening: people with a screening row in the period, else registered in it (as before)
                "where", where, "dates", GeoService.dateSql(Reporting.byScreening(F) ? "s.visit_date" : "m.created_date", F));
        Map<String, Object> row = first(db.iemr(sql, p));
        return row != null ? row : new LinkedHashMap<>();
    }

    /**
     * {@link #analysisSliceReporting} as SUMs over tbmja_agg_analysis. With a camp-window limit over
     * tbmja_agg_analysis_camp; by screening date over tbmja_agg_analysis_day.
     */
    Map<String, Object> analysisSliceAgg(Filters F) {
        if (Reporting.byScreening(F)) return analysisByScreeningAgg(F);
        Map<String, Object> p = new LinkedHashMap<>();
        // a camp-status limit: tbmja_agg_analysis_camp, the same rows once per camp day (Reporting.areaWhere)
        boolean camp = F.campWindows != null;
        String where = camp ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        String sql = analysisSums("p.people")
                + "FROM (SELECT a.sex, a.age_band band, a.pos tb, a.a_tn tn, a.a_cxr cxr, a.sym_p symP, a.sym_n symN, a.people\n"
                + "      FROM " + reporting.table(camp ? "tbmja_agg_analysis_camp" : "tbmja_agg_analysis") + " a\n"
                + "      WHERE 1 = 1 " + where + " " + GeoService.dateSql("a.day", F) + ") p";
        Map<String, Object> row = first(db.iemr(sql, p));
        return row != null ? row : new LinkedHashMap<>();
    }

    /**
     * {@link #analysisSliceReporting} by screening date summed from tbmja_agg_analysis_day: each person on their
     * first screening day in the period; symptomatic / asymptomatic when a day of theirs in the period has it.
     */
    private Map<String, Object> analysisByScreeningAgg(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String where = reporting.areaWhere(F, "a", p);
        if (where == null) return null;
        String in = F.to.isEmpty() ? "a.%s IS NOT NULL" : "a.%s IS NOT NULL AND a.%<s < DATE_ADD(:to, INTERVAL 1 DAY)";
        String sql = analysisSums("p.people")
                + "FROM (SELECT a.sex, a.age_band band, a.pos tb, a.a_tn tn, a.a_cxr cxr,\n"
                + "             CASE WHEN " + in.formatted("sp_next") + " THEN 1 ELSE 0 END symP,\n"
                + "             CASE WHEN " + in.formatted("sn_next") + " THEN 1 ELSE 0 END symN, a.people\n"
                + "      FROM " + reporting.table("tbmja_agg_analysis_day") + " a\n"
                + "      WHERE " + TbIndicatorService.firstInRange("a", F) + " " + where + ") p";
        Map<String, Object> row = first(db.iemr(sql, p));
        return row != null ? row : new LinkedHashMap<>();
    }

    // ------------------------------------------------------------------ registrations / households

    private static Object orDash(Object v) {
        return truthy(v) ? v : "—";
    }

    public Map<String, Object> registrationBreakdown(Filters F, boolean detail, int page) {
        if (!detail) return cache.filterMap(CACHE_NS + "registrations", F, () -> computeRegistrationBreakdown(F, false, 0));
        return computeRegistrationBreakdown(F, true, page);
    }

    private Map<String, Object> computeRegistrationBreakdown(Filters F, boolean detail, int page) {
        Map<String, Object> fast = reporting.attempt("registrationBreakdown.agg", () -> registrationAgg(F, detail, page));
        if (fast == null) fast = reporting.attempt("registrationBreakdown", () -> registrationReporting(F, detail, page));
        if (fast != null) return fast;
        SqlPart geo = personFilter(F);
        Map<String, Object> empty = params("total", 0L, "screened", 0L, "pending", 0L, "days", 0L, "latest", "",
                "districts", 0L, "teams", 0L, "rows", new ArrayList<>());
        try {
            Map<String, Object> sum = first(db.iemr(tpl("""
                    SELECT COUNT(DISTINCT mp.BenRegId) n,
                                  COUNT(DISTINCT CASE WHEN scr.ben_reg_id IS NOT NULL THEN mp.BenRegId END) screened,
                                  COUNT(DISTINCT CASE WHEN scr.ben_reg_id IS NULL THEN mp.BenRegId END) pending,
                                  COUNT(DISTINCT DATE(mp.CreatedDate)) days,
                                  MAX(DATE(mp.CreatedDate)) latest,
                                  COUNT(DISTINCT NULLIF(TRIM(ad.PermDistrict),'')) districts,
                                  COUNT(DISTINCT v.VanID) teams
                           FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           ${hit}
                           LEFT JOIN ${I}.m_van v ON v.VanID = mp.VanID
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             ${geoSql}""",
                    "geoJoin", geo.joinSql(), "hit", screeningHitJoin("mp.BenRegId"), "geoSql", geo.sql()), geo.params()));
            Map<String, Object> out = params(
                    "total", Num.l(get(sum, "n")),
                    "screened", Num.l(get(sum, "screened")),
                    "pending", Num.l(get(sum, "pending")),
                    "days", Num.l(get(sum, "days")),
                    "latest", Fmt.asDay(get(sum, "latest")),
                    "districts", Num.l(get(sum, "districts")),
                    "teams", Num.l(get(sum, "teams")),
                    "rows", new ArrayList<>());
            if (!detail) return out;
            String groupFrom = tpl("""
                    FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           LEFT JOIN ${I}.m_van v ON v.VanID = mp.VanID
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             AND mp.CreatedDate IS NOT NULL
                             ${geoSql}
                           GROUP BY DATE(mp.CreatedDate), ad.PermState, ad.PermDistrict, ad.PermSubDistrict, v.VanName""",
                    "geoJoin", geo.joinSql(), "geoSql", geo.sql());
            Map<String, Object> countRow = first(db.iemr("SELECT COUNT(*) AS total FROM (SELECT 1 " + groupFrom + ") g", geo.params()));
            Limits.Window win = Limits.pageWindow(page, Limits.SHEET, Limits.SHEET, Limits.SHEET);
            Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
            List<Map<String, Object>> rows = db.iemr(tpl("""
                    SELECT DATE(mp.CreatedDate) d,
                                  IFNULL(NULLIF(TRIM(ad.PermState),''), '—') state,
                                  IFNULL(NULLIF(TRIM(ad.PermDistrict),''), '—') district,
                                  IFNULL(NULLIF(TRIM(ad.PermSubDistrict),''), '—') block,
                                  IFNULL(NULLIF(TRIM(v.VanName),''), '—') team,
                                  COUNT(DISTINCT mp.BenRegId) n
                           ${groupFrom}
                           ORDER BY d DESC, n DESC, state, district, block, team
                           LIMIT ${size} OFFSET ${offset}""",
                    "groupFrom", groupFrom, "size", meta.get("size"), "offset", meta.get("offset")), geo.params());
            List<Map<String, Object>> outRows = new ArrayList<>();
            for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
                outRows.add(params(
                        "d", Fmt.asDay(r.get("d")),
                        "state", orDash(r.get("state")),
                        "district", orDash(r.get("district")),
                        "block", orDash(r.get("block")),
                        "team", orDash(r.get("team")),
                        "n", Num.l(r.get("n"))));
            }
            out.put("rows", outRows);
            out.put("page", meta.get("page"));
            out.put("size", meta.get("size"));
            out.put("pages", meta.get("pages"));
            out.put("rowTotal", meta.get("total"));
            out.put("hasMore", meta.get("hasMore"));
            return out;
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("registrationBreakdown", err);
        }
    }

    public Map<String, Object> householdBreakdown(Filters F, boolean detail, int page) {
        if (!detail) return cache.filterMap(CACHE_NS + "households", F, () -> computeHouseholdBreakdown(F, false, 0));
        return computeHouseholdBreakdown(F, true, page);
    }

    private Map<String, Object> computeHouseholdBreakdown(Filters F, boolean detail, int page) {
        Map<String, Object> fast = reporting.attempt("householdBreakdown.agg", () -> aggOrNull("households", () -> householdAgg(F, detail, page)));
        if (fast == null) fast = reporting.attempt("householdBreakdown", () -> householdReporting(F, detail, page));
        if (fast != null) return fast;
        SqlPart geo = personFilter(F);
        Map<String, Object> empty = params("total", 0L, "days", 0L, "latest", "", "villages", 0L, "teams", 0L, "rows", new ArrayList<>());
        String hh = "rm.houseoldId IS NOT NULL AND TRIM(CAST(rm.houseoldId AS CHAR)) != ''" + firstMemberLive();
        try {
            Map<String, Object> sum = first(db.iemr(tpl("""
                    SELECT COUNT(DISTINCT rm.houseoldId) n,
                                  COUNT(DISTINCT DATE(mp.CreatedDate)) days,
                                  MAX(DATE(mp.CreatedDate)) latest,
                                  COUNT(DISTINCT NULLIF(TRIM(ad.PermVillage),'')) villages,
                                  COUNT(DISTINCT v.VanID) teams
                           FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           LEFT JOIN ${D}.i_beneficiarydetails_rmnch rm
                             ON rm.BeneficiaryRegID = mp.BenRegId AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                           LEFT JOIN ${I}.m_van v ON v.VanID = mp.VanID
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             AND ${hh}
                             ${geoSql}""",
                    "geoJoin", geo.joinSql(), "hh", hh, "geoSql", geo.sql()), geo.params()));
            Map<String, Object> out = params(
                    "total", Num.l(get(sum, "n")),
                    "days", Num.l(get(sum, "days")),
                    "latest", Fmt.asDay(get(sum, "latest")),
                    "villages", Num.l(get(sum, "villages")),
                    "teams", Num.l(get(sum, "teams")),
                    "rows", new ArrayList<>());
            if (!detail) return out;
            String groupFrom = tpl("""
                    FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           LEFT JOIN ${D}.i_beneficiarydetails_rmnch rm
                             ON rm.BeneficiaryRegID = mp.BenRegId AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                           LEFT JOIN ${I}.m_van v ON v.VanID = mp.VanID
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             AND mp.CreatedDate IS NOT NULL
                             AND ${hh}
                             ${geoSql}
                           GROUP BY DATE(mp.CreatedDate), ad.PermState, ad.PermDistrict, ad.PermSubDistrict, ad.PermVillage, v.VanName""",
                    "geoJoin", geo.joinSql(), "hh", hh, "geoSql", geo.sql());
            Map<String, Object> countRow = first(db.iemr("SELECT COUNT(*) AS total FROM (SELECT 1 " + groupFrom + ") g", geo.params()));
            Limits.Window win = Limits.pageWindow(page, Limits.SHEET, Limits.SHEET, Limits.SHEET);
            Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
            List<Map<String, Object>> rows = db.iemr(tpl("""
                    SELECT DATE(mp.CreatedDate) d,
                                  IFNULL(NULLIF(TRIM(ad.PermState),''), '—') state,
                                  IFNULL(NULLIF(TRIM(ad.PermDistrict),''), '—') district,
                                  IFNULL(NULLIF(TRIM(ad.PermSubDistrict),''), '—') block,
                                  IFNULL(NULLIF(TRIM(ad.PermVillage),''), '—') village,
                                  IFNULL(NULLIF(TRIM(v.VanName),''), '—') team,
                                  COUNT(DISTINCT rm.houseoldId) n
                           ${groupFrom}
                           ORDER BY d DESC, n DESC, state, district, block, village, team
                           LIMIT ${size} OFFSET ${offset}""",
                    "groupFrom", groupFrom, "size", meta.get("size"), "offset", meta.get("offset")), geo.params());
            List<Map<String, Object>> outRows = new ArrayList<>();
            for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
                outRows.add(params(
                        "d", Fmt.asDay(r.get("d")),
                        "state", orDash(r.get("state")),
                        "district", orDash(r.get("district")),
                        "block", orDash(r.get("block")),
                        "village", orDash(r.get("village")),
                        "team", orDash(r.get("team")),
                        "n", Num.l(r.get("n"))));
            }
            out.put("rows", outRows);
            out.put("page", meta.get("page"));
            out.put("size", meta.get("size"));
            out.put("pages", meta.get("pages"));
            out.put("rowTotal", meta.get("total"));
            out.put("hasMore", meta.get("hasMore"));
            return out;
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("householdBreakdown", err);
        }
    }

    // ------------------------------------------------------------------ db_reporting breakdowns

    /** "FROM fact_ben_map m [extraJoin] WHERE filters AND registration date in period" (params into p). */
    /**
     * A household is counted once, on the registration of its first registered member: the row of member m (alias
     * m, household alias h) counts only when no other registered member of the household was registered before it
     * (same day: the lower BenRegId first). Over all members, whatever the area and date filters, so a household
     * falls in the area and period of its first member only. Uses tbmja_fact_household_member's household index.
     */
    /**
     * FROM / WHERE of the registered people with a household, each household on its first member only: by the
     * nightly tbmja_fact_household_first ({@code firstTable}), else by {@link #firstMemberReporting}.
     */
    private String householdFrom(Filters F, boolean firstTable, Map<String, Object> p) {
        String join = "JOIN " + reporting.table("tbmja_fact_ben_household") + " h ON h.ben_reg_id = m.ben_reg_id";
        if (firstTable) {
            return reportingRegFrom(F, join + "\nJOIN " + reporting.table("tbmja_fact_household_first")
                    + " hf ON hf.household_id = h.household_id AND hf.ben_reg_id = m.ben_reg_id", p);
        }
        return reportingRegFrom(F, join, p) + firstMemberReporting();
    }

    /**
     * Runs a household query with tbmja_fact_household_first once a successful nightly run has published it (until
     * then it is missing, or empty while the first run after this code is deployed builds it), else without it; and
     * again without it when it fails.
     */
    <T> T withFirstMember(java.util.function.Function<Boolean, T> query) {
        if (!reporting.published(List.of("tbmja_fact_household_first"))) return query.apply(false);
        try {
            return query.apply(true);
        } catch (RuntimeException err) {
            com.iemr.tbmja.support.Log.warn("households.first_member_fallback", com.iemr.tbmja.support.Log.err(err));
            return query.apply(false);
        }
    }

    String firstMemberReporting() {
        return "\n  AND NOT EXISTS (SELECT 1 FROM " + reporting.table("tbmja_fact_household_member") + " hm\n"
                + "    JOIN " + reporting.table("tbmja_fact_ben_map") + " m2 ON m2.ben_reg_id = hm.id\n"
                + "    WHERE hm.houseoldId = h.household_id AND hm.id <> m.ben_reg_id\n"
                + "      AND (m2.created_date < m.created_date OR (m2.created_date = m.created_date AND m2.ben_reg_id < m.ben_reg_id)))";
    }

    /** {@link #firstMemberReporting} on the live tables (rmnch alias rm, mapping alias mp). */
    String firstMemberLive() {
        return tpl("""

                 AND NOT EXISTS (SELECT 1 FROM ${D}.i_beneficiarydetails_rmnch rm2
                     JOIN ${D}.i_beneficiarymapping mp2 ON mp2.BenRegId = rm2.BeneficiaryRegID AND mp2.Deleted = 0
                     WHERE rm2.houseoldId = rm.houseoldId AND (rm2.Deleted = 0 OR rm2.Deleted IS NULL)
                       AND rm2.BeneficiaryRegID <> mp.BenRegId
                       AND (mp2.CreatedDate < mp.CreatedDate OR (mp2.CreatedDate = mp.CreatedDate AND mp2.BenRegId < mp.BenRegId)))""");
    }

    private String reportingRegFrom(Filters F, String extraJoin, Map<String, Object> p) {
        return "FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                + extraJoin + "\n"
                + "WHERE 1 = 1 " + reporting.mapWhere(F, "m", p) + " " + GeoService.dateSql("m.created_date", F);
    }

    /**
     * {@link #reportingRegFrom} for the beneficiary list: with dateBasis=screening, the people with a screening row
     * in the period instead of those registered in it.
     */
    private String reportingListFrom(Filters F, Map<String, Object> p) {
        return "FROM " + reporting.table("tbmja_fact_ben_map") + " m\n\n"
                + "WHERE 1 = 1 " + reporting.mapWhere(F, "m", p) + " " + reporting.regOrScreenDate("m", F);
    }

    /**
     * One page of a breakdown: "SELECT cols groupFrom ORDER BY d DESC, n DESC, keys" with the same paging and
     * row shape as the live breakdowns ({@code keys} after "d", then "n").
     */
    private void reportingPage(Map<String, Object> out, String groupFrom, String cols, Map<String, Object> p,
                               int page, String... keys) {
        Map<String, Object> countRow = first(db.iemr("SELECT COUNT(*) AS total FROM (SELECT 1 " + groupFrom + ") g", p));
        Limits.Window win = Limits.pageWindow(page, Limits.SHEET, Limits.SHEET, Limits.SHEET);
        Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
        List<Map<String, Object>> rows = db.iemr("SELECT " + cols + "\n" + groupFrom
                + "\nORDER BY d DESC, n DESC, " + String.join(", ", keys) + "\nLIMIT " + meta.get("size") + " OFFSET " + meta.get("offset"), p);
        List<Map<String, Object>> outRows = new ArrayList<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("d", Fmt.asDay(r.get("d")));
            for (String k : keys) o.put(k, orDash(r.get(k)));
            o.put("n", Num.l(r.get("n")));
            outRows.add(o);
        }
        out.put("rows", outRows);
        out.put("page", meta.get("page"));
        out.put("size", meta.get("size"));
        out.put("pages", meta.get("pages"));
        out.put("rowTotal", meta.get("total"));
        out.put("hasMore", meta.get("hasMore"));
    }

    private static String dashed(String col, String as) {
        return "IFNULL(NULLIF(TRIM(" + col + "),''), '—') " + as;
    }

    /** {@link #computeRegistrationBreakdown} from db_reporting. */
    private Map<String, Object> registrationReporting(Filters F, boolean detail, int page) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = reportingRegFrom(F, "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " b ON b.ben_reg_id = m.ben_reg_id", p);
        Map<String, Object> sum = first(db.iemr("""
                SELECT COUNT(DISTINCT m.ben_reg_id) n,
                       COUNT(DISTINCT CASE WHEN b.reached = 1 THEN m.ben_reg_id END) screened,
                       COUNT(DISTINCT CASE WHEN COALESCE(b.reached, 0) = 0 THEN m.ben_reg_id END) pending,
                       COUNT(DISTINCT DATE(m.created_date)) days,
                       MAX(DATE(m.created_date)) latest,
                       COUNT(DISTINCT NULLIF(TRIM(m.perm_district),'')) districts,
                       COUNT(DISTINCT m.team_van_id) teams
                """ + from, p));
        Map<String, Object> out = params(
                "total", Num.l(get(sum, "n")),
                "screened", Num.l(get(sum, "screened")),
                "pending", Num.l(get(sum, "pending")),
                "days", Num.l(get(sum, "days")),
                "latest", Fmt.asDay(get(sum, "latest")),
                "districts", Num.l(get(sum, "districts")),
                "teams", Num.l(get(sum, "teams")),
                "rows", new ArrayList<>());
        if (!detail) return out;
        String groupFrom = from + "\n  AND m.created_date IS NOT NULL\n"
                + "GROUP BY DATE(m.created_date), m.perm_state, m.perm_district, m.perm_sub_district, m.team_name";
        String cols = "DATE(m.created_date) d, " + dashed("m.perm_state", "state") + ", " + dashed("m.perm_district", "district")
                + ", " + dashed("m.perm_sub_district", "block") + ", " + dashed("m.team_name", "team")
                + ", COUNT(DISTINCT m.ben_reg_id) n";
        reportingPage(out, groupFrom, cols, p, page, "state", "district", "block", "team");
        return out;
    }

    /**
     * "FROM tbmja_agg_reg_day a WHERE ..." for F: registered people pre-computed per area, van set and
     * registration day ({@link #reportingRegFrom} summed). With a camp-window limit over tbmja_agg_reg_area; null when that table cannot answer F.
     */
    private String regAggFrom(Filters F, Map<String, Object> p) {
        // a camp-status limit: tbmja_agg_reg_area, the same rows once per camp day (Reporting.areaWhere)
        boolean camp = F.campWindows != null;
        String where = camp ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        return "FROM " + reporting.table(camp ? "tbmja_agg_reg_area" : "tbmja_agg_reg_day") + " a\n"
                + "WHERE 1 = 1 " + where + " " + GeoService.dateSql("a.day", F);
    }

    /** {@link #registrationReporting} summed from tbmja_agg_reg_day; null when F needs the per-person table. */
    private Map<String, Object> registrationAgg(Filters F, boolean detail, int page) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = regAggFrom(F, p);
        if (from == null) return null;
        Map<String, Object> sum = first(db.iemr("""
                SELECT COALESCE(SUM(a.people), 0) n,
                       COALESCE(SUM(CASE WHEN a.reached = 1 THEN a.people END), 0) screened,
                       COALESCE(SUM(CASE WHEN a.reached = 0 THEN a.people END), 0) pending,
                       COUNT(DISTINCT a.day) days,
                       MAX(a.day) latest,
                       COUNT(DISTINCT NULLIF(TRIM(a.perm_district),'')) districts,
                       COUNT(DISTINCT a.team_van_id) teams
                """ + from, p));
        Map<String, Object> out = params(
                "total", Num.l(get(sum, "n")),
                "screened", Num.l(get(sum, "screened")),
                "pending", Num.l(get(sum, "pending")),
                "days", Num.l(get(sum, "days")),
                "latest", Fmt.asDay(get(sum, "latest")),
                "districts", Num.l(get(sum, "districts")),
                "teams", Num.l(get(sum, "teams")),
                "rows", new ArrayList<>());
        if (!detail) return out;
        String groupFrom = from + "\n  AND a.day IS NOT NULL\n"
                + "GROUP BY a.day, a.perm_state, a.perm_district, a.perm_sub_district, a.team_name";
        String cols = "a.day d, " + dashed("a.perm_state", "state") + ", " + dashed("a.perm_district", "district")
                + ", " + dashed("a.perm_sub_district", "block") + ", " + dashed("a.team_name", "team")
                + ", SUM(a.people) n";
        reportingPage(out, groupFrom, cols, p, page, "state", "district", "block", "team");
        return out;
    }

    /** {@link #computeHouseholdBreakdown} from db_reporting. */
    private Map<String, Object> householdReporting(Filters F, boolean detail, int page) {
        return withFirstMember(first -> householdReporting(F, detail, page, first));
    }

    private Map<String, Object> householdReporting(Filters F, boolean detail, int page, boolean firstTable) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = householdFrom(F, firstTable, p);
        Map<String, Object> sum = first(db.iemr("""
                SELECT COUNT(DISTINCT h.household_id) n,
                       COUNT(DISTINCT DATE(m.created_date)) days,
                       MAX(DATE(m.created_date)) latest,
                       COUNT(DISTINCT NULLIF(TRIM(m.perm_village),'')) villages,
                       COUNT(DISTINCT m.team_van_id) teams
                """ + from, p));
        Map<String, Object> out = params(
                "total", Num.l(get(sum, "n")),
                "days", Num.l(get(sum, "days")),
                "latest", Fmt.asDay(get(sum, "latest")),
                "villages", Num.l(get(sum, "villages")),
                "teams", Num.l(get(sum, "teams")),
                "rows", new ArrayList<>());
        if (!detail) return out;
        String groupFrom = from + "\n  AND m.created_date IS NOT NULL\n"
                + "GROUP BY DATE(m.created_date), m.perm_state, m.perm_district, m.perm_sub_district, m.perm_village, m.team_name";
        String cols = "DATE(m.created_date) d, " + dashed("m.perm_state", "state") + ", " + dashed("m.perm_district", "district")
                + ", " + dashed("m.perm_sub_district", "block") + ", " + dashed("m.perm_village", "village")
                + ", " + dashed("m.team_name", "team") + ", COUNT(DISTINCT h.household_id) n";
        reportingPage(out, groupFrom, cols, p, page, "state", "district", "block", "village", "team");
        return out;
    }

    /**
     * Runs a query on a nightly agg table (tbmja_agg_household_day, tbmja_agg_screen_week); null, so the caller runs
     * its per-person query, when it fails: those tables are built by the nightly run, so they are missing until the
     * first run after this code is deployed.
     */
    <T> T aggOrNull(String what, java.util.function.Supplier<T> query) {
        try {
            return query.get();
        } catch (RuntimeException err) {
            Map<String, Object> f = new LinkedHashMap<>(com.iemr.tbmja.support.Log.err(err));
            f.put("what", what);
            com.iemr.tbmja.support.Log.warn("reporting.agg_fallback", f);
            return null;
        }
    }

    /**
     * "FROM tbmja_agg_household_day a WHERE ..." for F: households pre-counted per first member's registration day,
     * area, van set and team ({@link #householdFrom} summed). With a camp-window limit over tbmja_agg_household_camp; null when that table cannot answer F.
     */
    private String householdAggFrom(Filters F, Map<String, Object> p) {
        // a camp-status limit: tbmja_agg_household_camp, the first member once per camp day (Reporting.areaWhere)
        boolean camp = F.campWindows != null;
        String where = camp ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        return "FROM " + reporting.table(camp ? "tbmja_agg_household_camp" : "tbmja_agg_household_day") + " a\n"
                + "WHERE 1 = 1 " + where + " " + GeoService.dateSql("a.day", F);
    }

    /** {@link #householdReporting} summed from tbmja_agg_household_day; null when F needs the per-person tables. */
    private Map<String, Object> householdAgg(Filters F, boolean detail, int page) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = householdAggFrom(F, p);
        if (from == null) return null;
        Map<String, Object> sum = first(db.iemr("""
                SELECT COALESCE(SUM(a.households), 0) n,
                       COUNT(DISTINCT a.day) days,
                       MAX(a.day) latest,
                       COUNT(DISTINCT NULLIF(TRIM(a.perm_village),'')) villages,
                       COUNT(DISTINCT a.team_van_id) teams
                """ + from, p));
        Map<String, Object> out = params(
                "total", Num.l(get(sum, "n")),
                "days", Num.l(get(sum, "days")),
                "latest", Fmt.asDay(get(sum, "latest")),
                "villages", Num.l(get(sum, "villages")),
                "teams", Num.l(get(sum, "teams")),
                "rows", new ArrayList<>());
        if (!detail) return out;
        String groupFrom = from + "\n  AND a.day IS NOT NULL\n"
                + "GROUP BY a.day, a.perm_state, a.perm_district, a.perm_sub_district, a.perm_village, a.team_name";
        String cols = "a.day d, " + dashed("a.perm_state", "state") + ", " + dashed("a.perm_district", "district")
                + ", " + dashed("a.perm_sub_district", "block") + ", " + dashed("a.perm_village", "village")
                + ", " + dashed("a.team_name", "team") + ", SUM(a.households) n";
        reportingPage(out, groupFrom, cols, p, page, "state", "district", "block", "village", "team");
        return out;
    }

    /** Households per registration week from tbmja_agg_household_day ({@link #weeklyHouseholdsReporting} summed). */
    private List<Map<String, Object>> weeklyHouseholdsAgg(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = householdAggFrom(F, p);
        if (from == null) return null;
        return db.iemr("SELECT YEARWEEK(a.day, 1) yw, MIN(a.day) weekStart, SUM(a.households) n\n"
                + from + "\n  AND a.day >= DATE_SUB(CURDATE(), INTERVAL " + Limits.WEEKLY_WEEKS + " WEEK)\n"
                + "GROUP BY YEARWEEK(a.day, 1)\nORDER BY yw DESC\nLIMIT " + Limits.WEEKLY_WEEKS, p);   // newest weeks
    }

    /**
     * {@link #weeklyReporting} summed from tbmja_agg_screen_week; null when F needs the per-person tables. Rows of the
     * request's basis (as weeklyReporting picks its date); a person counts once a week, on the row in the range whose
     * previous day that week (prev_in_week) is before the range starts: the chart's first week day, and with
     * dateBasis=screening also from. Presumptive: the person's X-ray says so (xpres) on that row, else their first
     * symptomatic day of the week in the range (prev_sym).
     */
    private List<Map<String, Object>> weeklyAgg(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        // a camp-status limit: tbmja_agg_screen_week_camp, the same rows once per camp day (Reporting.areaWhere)
        boolean camp = F.campWindows != null;
        String where = camp ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        List<Map<String, Object>> hh = weeklyHouseholdsAgg(F);
        boolean byReg = Reporting.byRegistration(F);
        boolean byScr = Reporting.byScreening(F);
        p.put("wbasis", byReg ? "R" : byScr ? "S" : "D");
        String start = "DATE_SUB(CURDATE(), INTERVAL " + Limits.WEEKLY_WEEKS + " WEEK)";
        String fromCut = byScr && !F.from.isEmpty() ? " OR %s < :from" : "";
        String first = "(a.prev_in_week IS NULL OR a.prev_in_week < " + start + fromCut.formatted("a.prev_in_week") + ")";
        String firstSym = "(a.prev_sym IS NULL OR a.prev_sym < " + start + fromCut.formatted("a.prev_sym") + ")";
        String sql = "SELECT YEARWEEK(a.day, 1) yw, MIN(a.day) weekStart,\n"
                + "       COALESCE(SUM(CASE WHEN " + first + " THEN a.people END), 0) n,\n"
                + "       COALESCE(SUM(CASE WHEN " + first + " AND a.cxr = 1 THEN a.people END), 0) cxr,\n"
                + "       COALESCE(SUM(CASE WHEN (a.xpres = 1 AND " + first + ")\n"
                + "                           OR (a.xpres = 0 AND a.sym = 1 AND " + firstSym + ") THEN a.people END), 0) presumptive,\n"
                + "       COALESCE(SUM(CASE WHEN " + first + " AND a.pos = 1 THEN a.people END), 0) tbDetected,\n"
                + "       COALESCE(SUM(CASE WHEN " + first + " AND a.pos = 1 AND a.tx = 1 THEN a.people END), 0) treated\n"
                + "FROM " + reporting.table(camp ? "tbmja_agg_screen_week_camp" : "tbmja_agg_screen_week") + " a\n"
                + "WHERE a.basis = :wbasis\n"
                + "  AND a.day >= " + start + "\n"
                + "  " + where + " " + GeoService.dateSql(byReg || byScr ? "a.day" : "a.reg_day", F) + "\n"
                + "GROUP BY YEARWEEK(a.day, 1)\nORDER BY yw DESC\nLIMIT " + Limits.WEEKLY_WEEKS;   // newest weeks; withHouseholds sorts
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.iemr(sql, p)) out.add(weekRow(r));
        return withHouseholds(out, hh);
    }

    /** {@link #computeWeeklyScreened} from db_reporting. */
    private List<Map<String, Object>> weeklyReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        // dateBasis: weeks and period on that one date; none = as before (screening week, registration period)
        boolean byReg = Reporting.byRegistration(F);
        boolean byScr = Reporting.byScreening(F);
        String when = byReg ? "m.created_date" : byScr ? "s.visit_date" : "COALESCE(s.visit_date, m.created_date)";
        String sql = "SELECT YEARWEEK(" + when + ", 1) yw, MIN(DATE(" + when + ")) weekStart, COUNT(DISTINCT m.ben_reg_id) n,\n"
                + "       COUNT(DISTINCT CASE WHEN b.cxr = 1 THEN m.ben_reg_id END) cxr,\n"
                + "       COUNT(DISTINCT CASE WHEN s.sym_yes = 1 OR b.xpres = 1 THEN m.ben_reg_id END) presumptive,\n"
                + "       COUNT(DISTINCT CASE WHEN b.pos = 1 THEN m.ben_reg_id END) tbDetected,\n"
                + "       COUNT(DISTINCT CASE WHEN b.pos = 1 AND b.tx = 1 THEN m.ben_reg_id END) treated\n"
                + "FROM " + reporting.table("tbmja_fact_tb_screen") + " s\n"
                + "JOIN " + reporting.table("tbmja_fact_ben_map") + " m ON m.ben_reg_id = s.ben_reg_id\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " b ON b.ben_reg_id = s.ben_reg_id\n"
                + "WHERE s.del0 = 1\n"
                + "  AND " + when + " >= DATE_SUB(CURDATE(), INTERVAL " + Limits.WEEKLY_WEEKS + " WEEK)\n"
                + "  " + reporting.mapWhere(F, "m", p) + " " + GeoService.dateSql(byScr ? "s.visit_date" : "m.created_date", F) + "\n"
                + "GROUP BY YEARWEEK(" + when + ", 1)\nORDER BY yw DESC\nLIMIT " + Limits.WEEKLY_WEEKS;   // newest weeks; withHouseholds sorts
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.iemr(sql, p)) out.add(weekRow(r));
        return withHouseholds(out, weeklyHouseholdsReporting(F));
    }

    /**
     * One week of the chart: d / main (first visit day, screened; the svg and older screens), date (the Monday it
     * starts on), screened, cxr and presumptive (of the people screened that week). partial is added per request.
     */
    static Map<String, Object> weekRow(Map<String, Object> r) {
        String d = Fmt.asDay(r.get("weekStart"));
        String monday = d;
        try {
            monday = LocalDate.parse(d).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString();
        } catch (RuntimeException notADay) {
            // keep the day as given
        }
        return params("d", d, "main", numOut(toNumU(r.get("n"))),
                "date", monday, "screened", Num.l(r.get("n")), "cxr", Num.l(r.get("cxr")),
                "presumptive", Num.l(r.get("presumptive")),
                // of the people screened that week: TB detected (2.0 rule) and of them put on treatment (3.0 rule)
                "tbDetected", Num.l(r.get("tbDetected")), "treated", Num.l(r.get("treated")),
                // households enumerated that week (registration week), merged in by withHouseholds
                "households", Num.l(r.get("households")));
    }

    /** The Monday of the week holding day d (d itself when it is not a day). */
    private static String mondayOf(Object day) {
        String d = Fmt.asDay(day);
        try {
            return LocalDate.parse(d).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString();
        } catch (RuntimeException notADay) {
            return d;
        }
    }

    /**
     * The weeks with households (rows of weekStart, n = households enumerated that week) put in by their Monday; a
     * week with households and no screening is added with zero counts. Sorted by week, last WEEKLY_WEEKS kept.
     */
    static List<Map<String, Object>> withHouseholds(List<Map<String, Object>> weeks, List<Map<String, Object>> hh) {
        Map<String, Map<String, Object>> byMonday = new java.util.TreeMap<>();
        for (Map<String, Object> w : weeks) byMonday.put(String.valueOf(w.get("date")), new LinkedHashMap<>(w));
        for (Map<String, Object> r : hh == null ? List.<Map<String, Object>>of() : hh) {
            String monday = mondayOf(r.get("weekStart"));
            Map<String, Object> w = byMonday.get(monday);
            if (w == null) {
                w = weekRow(params("weekStart", monday, "n", 0L));
                byMonday.put(monday, w);
            }
            w.put("households", Num.l(w.get("households")) + Num.l(r.get("n")));
        }
        List<Map<String, Object>> out = new ArrayList<>(byMonday.values());
        return out.size() > Limits.WEEKLY_WEEKS ? new ArrayList<>(out.subList(out.size() - Limits.WEEKLY_WEEKS, out.size())) : out;
    }

    /** Households enumerated per registration week (weekStart, n) from db_reporting, as {@link #householdReporting}. */
    private List<Map<String, Object>> weeklyHouseholdsReporting(Filters F) {
        return withFirstMember(first -> weeklyHouseholdsReporting(F, first));
    }

    private List<Map<String, Object>> weeklyHouseholdsReporting(Filters F, boolean firstTable) {
        Map<String, Object> p = new LinkedHashMap<>();
        String from = householdFrom(F, firstTable, p);
        return db.iemr("SELECT YEARWEEK(m.created_date, 1) yw, MIN(DATE(m.created_date)) weekStart, COUNT(DISTINCT h.household_id) n\n"
                + from + "\n  AND m.created_date >= DATE_SUB(CURDATE(), INTERVAL " + Limits.WEEKLY_WEEKS + " WEEK)\n"
                + "GROUP BY YEARWEEK(m.created_date, 1)\nORDER BY yw DESC\nLIMIT " + Limits.WEEKLY_WEEKS, p);   // newest weeks
    }

    /** The weeks with partial = true for the one holding today (still in progress). */
    static List<Map<String, Object>> markPartial(List<Map<String, Object>> weeks, LocalDate today) {
        LocalDate monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> w : weeks) {
            Map<String, Object> c = new LinkedHashMap<>(w);
            c.put("partial", monday.toString().equals(String.valueOf(w.get("date"))));
            out.add(c);
        }
        return out;
    }

    /** {@link #computeMatrixCounts} record from db_reporting (s = fact_ben: cxr, xpres, tested, pregnant). */
    private Map<String, Object> matrixReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String sql = "SELECT " + String.join(",\n       ", matrixSums(true)) + "\n"
                + "FROM (\n"
                + "  SELECT sc.ben_reg_id ben, MAX(sc.sym_yes = 1 OR sc.asym_yes = 1) sym, MAX(sc.sym_yes) sympt,\n"
                + "         MIN(sc.visit_date) visit, MAX(m.created_date) reg, MAX(m.gender) gender, MAX(m.dob) dob\n"
                + "  FROM " + reporting.table("tbmja_fact_tb_screen") + " sc\n"
                + "  JOIN " + reporting.table("tbmja_fact_ben_map") + " m ON m.ben_reg_id = sc.ben_reg_id\n"
                + "  WHERE 1 = 1 " + reporting.mapWhere(F, "m", p) + " " + Reporting.regDate("m", F)
                + " " + Reporting.screenDate("sc.visit_date", F) + "\n"
                + "  GROUP BY sc.ben_reg_id\n"
                + ") p\n"
                + "LEFT JOIN " + reporting.table("tbmja_fact_ben") + " s ON s.ben_reg_id = p.ben";
        Map<String, Object> rec = first(db.iemr(sql, p));
        return rec == null ? new LinkedHashMap<>() : rec;
    }

    /**
     * {@link #matrixReporting} as SUMs over tbmja_agg_matrix_day: each person on their first day in the period,
     * aged on their registration date; a symptom answer (sym: 1.0, sympt: sympotomatic 'Yes') in the period = their next such day is on
     * or before to. Presumptive (1.2) = sympt in the period OR a.xpres. By registration date or with a camp-window
     * limit the same over tbmja_agg_person_day; null when that table cannot answer F (Reporting.areaWhere).
     */
    Map<String, Object> matrixAgg(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        boolean byReg = Reporting.byRegistration(F);
        // by registration date or with a camp-status limit: tbmja_agg_person_day (ReportingProfileSql.personDay)
        boolean area = byReg || F.campWindows != null;
        String where = area ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        // by registration date: each person registered in the period once, on their first row, all their days
        boolean dated = !byReg && (!F.from.isEmpty() || !F.to.isEmpty());
        String band = dated ? "a.age_band" : "a.f_age_band";
        java.util.function.Function<String, String> next = col -> dated
                ? "(a." + col + "_next IS NOT NULL" + (F.to.isEmpty() ? "" : " AND a." + col + "_next < DATE_ADD(:to, INTERVAL 1 DAY)") + ")"
                : "a.f_" + col + " = 1";
        // a symptom answer (sym) and sympotomatic 'Yes' (sympt): on tbmja_agg_person_day sym is "sym or asym"
        java.util.function.Function<String, String> inPeriod = !area ? next
                : col -> "sym".equals(col) ? "(" + next.apply("sym") + " OR " + next.apply("asym") + ")" : next.apply("sym");
        List<String> sums = new ArrayList<>();
        for (String[] row : MATRIX_ROWS) {
            String k = row[0];
            String c = matrixAggBucket(k, band);
            String sum = "SUM(CASE WHEN " + c + "%s THEN a.people ELSE 0 END) %s_" + k;
            sums.add(sum.formatted("", "scr"));
            sums.add(sum.formatted(" AND " + inPeriod.apply("sym"), "sym"));
            sums.add(sum.formatted(" AND a.cxr = 1", "cxr"));
            sums.add(sum.formatted(" AND a.tested = 1", "tn"));
            sums.add(sum.formatted(" AND " + inPeriod.apply("sym"), "cxrEl"));
            sums.add(sum.formatted(" AND (a.xpres = 1 OR " + inPeriod.apply("sympt") + ")", "tnEl"));
        }
        String rows = byReg ? "a.first = 1 " + GeoService.dateSql("a.reg_day", F) : TbIndicatorService.firstInRange("a", F);
        String sql = "SELECT " + String.join(",\n       ", sums) + "\n"
                + "FROM " + reporting.table(area ? "tbmja_agg_person_day" : "tbmja_agg_matrix_day") + " a\n"
                + "WHERE " + rows + " " + where;
        Map<String, Object> rec = first(db.iemr(sql, p));
        return rec == null ? new LinkedHashMap<>() : rec;
    }

    /** A matrix bucket on tbmja_agg_matrix_day (age bands as ReportingEtlSql.ageBand). */
    static String matrixAggBucket(String k, String band) {
        return switch (k) {
            case "ALL" -> "1 = 1";
            case "M", "F", "T", "U" -> "a.sex = '" + k + "'";
            case "PW" -> "a.preg = 1";
            case "a0" -> band + " = 0";
            case "a1" -> band + " = 1";
            case "a5" -> band + " = 2";
            case "a15" -> band + " = 3";
            case "a30" -> band + " = 4";
            case "a60" -> band + " = 5";
            case "aU" -> band + " = 9";
            default -> throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-group");
        };
    }

    // ------------------------------------------------------------------ weekly / matrix

    public List<Map<String, Object>> weeklyScreened(Filters F) {
        // partial is set after the cache, so a cached list still marks the right week
        return markPartial(cache.filter(CACHE_NS + "weekly", F, LIST, () -> computeWeeklyScreened(F)), LocalDate.now(Fmt.IST));
    }

    private List<Map<String, Object>> computeWeeklyScreened(Filters F) {
        List<Map<String, Object>> fast = reporting.attempt("weeklyScreened.agg", () -> aggOrNull("weekly", () -> weeklyAgg(F)));
        if (fast == null) fast = reporting.attempt("weeklyScreened", () -> weeklyReporting(F));
        if (fast != null) return fast;
        SqlPart geo = personFilter(F);
        try {
            List<Map<String, Object>> rows = db.iemr(tpl("""
                    SELECT YEARWEEK(COALESCE(s.visit_date, mp.CreatedDate), 1) yw,
                                  MIN(DATE(COALESCE(s.visit_date, mp.CreatedDate))) weekStart,
                                  COUNT(DISTINCT mp.BenRegId) n,
                                  COUNT(DISTINCT CASE WHEN b.cxr = 1 THEN mp.BenRegId END) cxr,
                                  COUNT(DISTINCT CASE WHEN s.sympotomatic = 'Yes' OR b.xpres = 1 THEN mp.BenRegId END) presumptive,
                                  COUNT(DISTINCT CASE WHEN b.pos = 1 THEN mp.BenRegId END) tbDetected,
                                  COUNT(DISTINCT CASE WHEN b.pos = 1 AND c.tx = 1 THEN mp.BenRegId END) treated
                           FROM ${I}.tb_screening s
                           ${permJoin}
                           ${geoJoin}
                           LEFT JOIN (
                             SELECT sp.benRegID ben,
                                    MAX(sp.chest_xray_result IS NOT NULL) cxr,
                                    MAX(sp.chest_xray_result IN ('TB Presumptive', 'Positive')) xpres,
                                    MAX(sp.sputum_test_result = 'TB Positive') pos
                             FROM ${I}.tb_suspected sp
                             WHERE sp.benRegID IS NOT NULL
                             GROUP BY sp.benRegID
                           ) b ON b.ben = s.ben_reg_id
                           LEFT JOIN (
                             SELECT cs.benRegID ben, MAX(cs.treatment_start_date IS NOT NULL) tx
                             FROM ${I}.tb_confirmed_cases cs
                             WHERE cs.benRegID IS NOT NULL
                             GROUP BY cs.benRegID
                           ) c ON c.ben = s.ben_reg_id
                           WHERE s.deleted = 0
                             AND s.ben_reg_id IS NOT NULL
                             AND COALESCE(s.visit_date, mp.CreatedDate) >= DATE_SUB(CURDATE(), INTERVAL ${weeks} WEEK)
                             ${geoSql}
                           GROUP BY YEARWEEK(COALESCE(s.visit_date, mp.CreatedDate), 1)
                           ORDER BY yw DESC
                           LIMIT ${weeks}""",
                    "permJoin", permJoin("s.ben_reg_id"), "geoJoin", geo.joinSql(), "weeks", Limits.WEEKLY_WEEKS,
                    "geoSql", geo.sql()), geo.params());
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> r : rows) out.add(weekRow(r));
            List<Map<String, Object>> hh = db.iemr(tpl("""
                    SELECT YEARWEEK(mp.CreatedDate, 1) yw,
                                  MIN(DATE(mp.CreatedDate)) weekStart,
                                  COUNT(DISTINCT rm.houseoldId) n
                           FROM ${D}.i_beneficiarymapping mp
                           INNER JOIN ${D}.i_beneficiaryaddress ad
                             ON ${ADDR_MP} AND ad.Deleted = 0
                           ${geoJoin}
                           LEFT JOIN ${D}.i_beneficiarydetails_rmnch rm
                             ON rm.BeneficiaryRegID = mp.BenRegId AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                           WHERE mp.Deleted = 0
                             AND mp.BenRegId IS NOT NULL
                             AND rm.houseoldId IS NOT NULL AND TRIM(CAST(rm.houseoldId AS CHAR)) != ''${first}
                             AND mp.CreatedDate >= DATE_SUB(CURDATE(), INTERVAL ${weeks} WEEK)
                             ${geoSql}
                           GROUP BY YEARWEEK(mp.CreatedDate, 1)
                           ORDER BY yw DESC
                           LIMIT ${weeks}""",
                    "geoJoin", geo.joinSql(), "weeks", Limits.WEEKLY_WEEKS, "geoSql", geo.sql(), "first", firstMemberLive()),
                    geo.params());
            return withHouseholds(out, hh);
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("weeklyScreened", err);
        }
    }

    public List<Map<String, Object>> matrixCounts(Filters F) {
        return cache.filter(CACHE_NS + "matrix", F, LIST, () -> computeMatrixCounts(F));
    }

    private static Map<String, Object> matrixRow(String k, String l, String grp, boolean sub) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("k", k);
        r.put("l", l);
        r.put("grp", grp);
        if (sub) r.put("sub", true);
        r.put("group", k);
        return r;
    }

    /** Buckets of the matrix (DB-19): key, label, group, overlapping sub-group. */
    private static final String[][] MATRIX_ROWS = {
            {"M", "Male", "By sex", ""}, {"F", "Female", "By sex", ""}, {"T", "Transgender", "By sex", ""},
            {"U", "Sex not recorded", "By sex", ""}, {"PW", "Pregnant women", "By sex", "sub"},
            {"a0", "Children 0–1 yr", "By age", ""}, {"a1", "Children >1–5 yrs", "By age", ""},
            {"a5", "Children >5–15 yrs", "By age", ""}, {"a15", "Adults >15–30 yrs", "By age", ""},
            {"a30", "Adults >30–60 yrs", "By age", ""}, {"a60", "Adults >60 yrs", "By age", ""},
            {"aU", "Age not recorded", "By age", ""}, {"ALL", "Total", "Total", ""}};

    /** Condition for one matrix bucket on the per-person row {@code p}; age on the registration date (p.reg). */
    String matrixBucketSql(String k) {
        String sex = "UPPER(IFNULL(p.gender, ''))";
        String age = "TIMESTAMPDIFF(YEAR, p.dob, COALESCE(p.reg, CURDATE()))";
        return switch (k) {
            case "ALL" -> "1 = 1";
            case "M" -> sex + " LIKE 'M%'";
            case "F" -> sex + " LIKE 'F%'";
            case "T" -> sex + " LIKE 'T%'";
            case "U" -> "NOT (" + sex + " LIKE 'M%' OR " + sex + " LIKE 'F%' OR " + sex + " LIKE 'T%')";
            case "PW" -> sex + " LIKE 'F%' AND " + pregnantExists("p.ben");
            case "a0" -> "p.dob IS NOT NULL AND " + age + " < 1";
            case "a1" -> "p.dob IS NOT NULL AND " + age + " >= 1 AND " + age + " <= 5";
            case "a5" -> "p.dob IS NOT NULL AND " + age + " > 5 AND " + age + " <= 15";
            case "a15" -> "p.dob IS NOT NULL AND " + age + " > 15 AND " + age + " <= 30";
            case "a30" -> "p.dob IS NOT NULL AND " + age + " > 30 AND " + age + " <= 60";
            case "a60" -> "p.dob IS NOT NULL AND " + age + " > 60";
            case "aU" -> "p.dob IS NULL";
            default -> throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-group");
        };
    }

    /**
     * Screened population matrix (DB-19..21). People = a tb_screening row in the period, address
     * village in the area. Columns follow "Logic and Formulas.xlsx":
     * <ul>
     *   <li>sym = TB symptom screening done (1.0: sympotomatic = 'Yes' OR asymptomatic = 'Yes')</li>
     *   <li>cxr = chest X-ray done (1.1: tb_suspected.chest_xray_result IS NOT NULL); eligible =
     *       screened (1.0)</li>
     *   <li>tn = Truenat done (1.5: sputum_test_result IS NOT NULL); eligible = presumptive TB
     *       (1.2: sympotomatic = 'Yes' in the period OR chest X-ray TB Presumptive / Positive), as the
     *       outcomes' tnEligible</li>
     * </ul>
     * Sex rows and age rows each add up to Total; Pregnant women overlaps Female and is not added.
     * Each row's {@code group} plus an outcome (scr, sym, cxr, tn) opens the beneficiary list (DB-22).
     */
    /**
     * One SUM per matrix bucket and column over per-person rows p and suspected flags s. With
     * {@code reporting}, s is db_reporting's fact_ben (Truenat = s.tested, pregnancy = s.pregnant).
     */
    private List<String> matrixSums(boolean fromReporting) {
        List<String> sums = new ArrayList<>();
        String tn = fromReporting ? "s.tested" : "s.tn";
        for (String[] row : MATRIX_ROWS) {
            String k = row[0];
            String c = fromReporting && "PW".equals(k)
                    ? "UPPER(IFNULL(p.gender, '')) LIKE 'F%' AND IFNULL(s.pregnant, 0) = 1"
                    : matrixBucketSql(k);
            sums.add("SUM(CASE WHEN " + c + " THEN 1 ELSE 0 END) scr_" + k);
            sums.add("SUM(CASE WHEN " + c + " AND p.sym = 1 THEN 1 ELSE 0 END) sym_" + k);
            sums.add("SUM(CASE WHEN " + c + " AND s.cxr = 1 THEN 1 ELSE 0 END) cxr_" + k);
            sums.add("SUM(CASE WHEN " + c + " AND " + tn + " = 1 THEN 1 ELSE 0 END) tn_" + k);
            sums.add("SUM(CASE WHEN " + c + " AND p.sym = 1 THEN 1 ELSE 0 END) cxrEl_" + k);
            sums.add("SUM(CASE WHEN " + c + " AND (p.sympt = 1 OR s.xpres = 1) THEN 1 ELSE 0 END) tnEl_" + k);
        }
        return sums;
    }

    private List<Map<String, Object>> computeMatrixCounts(Filters F) {
        Map<String, Object> aggRec = reporting.attempt("matrixCounts.agg", () -> matrixAgg(F));
        if (aggRec != null) return matrixRows(aggRec);
        Map<String, Object> fastRec = reporting.attempt("matrixCounts", () -> matrixReporting(F));
        if (fastRec != null) return matrixRows(fastRec);
        SqlPart place = geoService.permFilterSql(F, "ad");
        List<String> sums = matrixSums(false);
        String sql = tpl("""
                SELECT ${sums}
                FROM (
                  SELECT sr.ben_reg_id ben,
                         MAX(sr.sympotomatic = 'Yes' OR sr.asymptomatic = 'Yes') sym,
                         MAX(sr.sympotomatic = 'Yes') sympt,
                         MIN(sr.visit_date) visit,
                         MAX(mp.CreatedDate) reg,
                         MAX(d.Gender) gender,
                         MAX(d.DOB) dob
                  FROM ${I}.tb_screening sr
                  INNER JOIN ${D}.i_beneficiarymapping mp ON mp.BenRegId = sr.ben_reg_id AND mp.Deleted = 0
                  INNER JOIN ${D}.i_beneficiaryaddress ad ON ${ADDR_MP} AND ad.Deleted = 0
                  ${details}
                  WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL
                    ${dates}
                    ${geoSql}
                  GROUP BY sr.ben_reg_id
                ) p
                LEFT JOIN (
                  SELECT sp.benRegID ben,
                         MAX(sp.chest_xray_result IS NOT NULL) cxr,
                         MAX(sp.chest_xray_result IN ('TB Presumptive', 'Positive')) xpres,
                         MAX(sp.sputum_test_result IS NOT NULL) tn
                  FROM ${I}.tb_suspected sp
                  WHERE sp.benRegID IS NOT NULL
                  GROUP BY sp.benRegID
                ) s ON s.ben = p.ben""",
                "sums", String.join(",\n       ", sums), "details", detailsFromMap(),
                "dates", GeoService.dateSql("sr.visit_date", F), "geoSql", place.sql());
        Map<String, Object> rec = first(NativeQueryRepository.checked("matrixCounts", () -> db.iemr(sql, place.params())));
        return matrixRows(rec);
    }

    /** The matrix rows (counts and percentages) from one record of SUMs. */
    private static List<Map<String, Object>> matrixRows(Map<String, Object> rec) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String[] def : MATRIX_ROWS) {
            String k = def[0];
            Map<String, Object> r = matrixRow(k, def[1], def[2], "sub".equals(def[3]));
            long scr = Num.l(get(rec, "scr_" + k));
            long sym = Num.l(get(rec, "sym_" + k));
            long cxr = Num.l(get(rec, "cxr_" + k));
            long tn = Num.l(get(rec, "tn_" + k));
            long cxrEl = Num.l(get(rec, "cxrEl_" + k));
            long tnEl = Num.l(get(rec, "tnEl_" + k));
            r.put("scr", scr);
            r.put("sym", sym);
            r.put("cxr", cxr);
            r.put("tn", tn);
            r.put("cxrEligible", cxrEl);
            r.put("tnEligible", tnEl);
            r.put("symPct", pct1(sym, scr));
            r.put("cxrPct", pct1(cxr, cxrEl));
            r.put("tnPct", pct1(tn, tnEl));
            rows.add(r);
        }
        return rows;
    }

    /** Percent with one decimal, or null when the eligible group is empty. */
    static Double pct1(long part, long whole) {
        return whole <= 0 ? null : Math.round(part * 1000.0 / whole) / 10.0;
    }

    // ------------------------------------------------------------------ unscreened

    public Map<String, Object> unscreenedPopulation(Filters F) {
        return cache.filterMap(CACHE_NS + "unscreened", F, () -> computeUnscreenedPopulation(F));
    }

    private Map<String, Object> computeUnscreenedPopulation(Filters F) {
        String[] keys = {"enumerated", "reached", "total", "male", "female", "trans", "unknown", "noId", "pregnant", "children15"};
        Map<String, Object> agg = reporting.attempt("unscreenedPopulation.agg", () -> unscreenedAgg(F));
        if (agg != null) return agg;
        Map<String, Object> fast = reporting.attempt("unscreenedPopulation", () -> {
            Map<String, Object> row = first(unscreenedReporting(F));
            Map<String, Object> out = new LinkedHashMap<>();
            for (String k : keys) out.put(k, Num.l(get(row, k)));
            return out;
        });
        if (fast != null) return fast;
        SqlPart place = geoService.permFilterSql(F, "ad");
        String notScreened = "scr.ben IS NULL";
        String sql = tpl("""
                SELECT
                  COUNT(DISTINCT mp.BenRegId) enumerated,
                  COUNT(DISTINCT CASE WHEN scr.ben IS NOT NULL THEN mp.BenRegId END) reached,
                  COUNT(DISTINCT CASE WHEN ${ns} THEN mp.BenRegId END) total,
                  COUNT(DISTINCT CASE WHEN ${ns} AND UPPER(IFNULL(d.Gender,'')) LIKE 'M%' THEN mp.BenRegId END) male,
                  COUNT(DISTINCT CASE WHEN ${ns} AND UPPER(IFNULL(d.Gender,'')) LIKE 'F%' THEN mp.BenRegId END) female,
                  COUNT(DISTINCT CASE WHEN ${ns} AND UPPER(IFNULL(d.Gender,'')) LIKE 'T%' THEN mp.BenRegId END) trans,
                  COUNT(DISTINCT CASE WHEN ${ns} AND NOT (UPPER(IFNULL(d.Gender,'')) LIKE 'M%' OR UPPER(IFNULL(d.Gender,'')) LIKE 'F%'
                    OR UPPER(IFNULL(d.Gender,'')) LIKE 'T%') THEN mp.BenRegId END) unknown,
                  0 noId,
                  COUNT(DISTINCT CASE WHEN ${ns} AND UPPER(IFNULL(d.Gender,'')) LIKE 'F%' AND ${pregnant} THEN mp.BenRegId END) pregnant,
                  COUNT(DISTINCT CASE WHEN ${ns} AND d.DOB IS NOT NULL AND TIMESTAMPDIFF(YEAR, d.DOB, COALESCE(mp.CreatedDate, CURDATE())) <= 15 THEN mp.BenRegId END) children15
                FROM ${D}.i_beneficiarymapping mp
                INNER JOIN ${D}.i_beneficiaryaddress ad ON ${ADDR_MP} AND ad.Deleted = 0
                ${details}
                LEFT JOIN (
                  SELECT DISTINCT sr.ben_reg_id ben
                  FROM ${I}.tb_screening sr
                  WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL
                    AND (sr.sympotomatic = 'Yes' OR sr.asymptomatic = 'Yes')
                    ${dates}
                ) scr ON scr.ben = mp.BenRegId
                WHERE mp.Deleted = 0 AND mp.BenRegId IS NOT NULL
                  ${geoSql}""",
                "ns", notScreened, "pregnant", pregnantExists("mp.BenRegId"), "details", detailsFromMap(),
                "dates", GeoService.dateSql("sr.visit_date", F), "geoSql", place.sql());
        Map<String, Object> row = first(NativeQueryRepository.checked("unscreenedPopulation", () -> db.iemr(sql, place.params())));
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : keys) out.put(k, Num.l(get(row, k)));
        return out;
    }

    /**
     * {@link #unscreenedReporting} as SUMs over tbmja_agg_unscreened: registered rows (reg = 1) minus the
     * screened ones (first symptom-answer day in the period). By registration date or with a camp-window limit the
     * same over tbmja_agg_unscreened_area; null when that table cannot answer F (Reporting.areaWhere).
     */
    Map<String, Object> unscreenedAgg(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        boolean byReg = Reporting.byRegistration(F);
        boolean area = byReg || F.campWindows != null;
        // by registration date or with a camp-status limit: tbmja_agg_unscreened_area (ReportingProfileSql.unscreenedArea)
        String where = area ? reporting.areaWhere(F, "a", p) : reporting.aggWhere(F, "a", p);
        if (where == null) return null;
        String table = area ? "tbmja_agg_unscreened_area" : "tbmja_agg_unscreened";
        String screened;
        String left;
        if (byReg) {
            // the people registered in the period (their own row), screened with a symptom answer on any date
            where = "AND a.reg = 1 " + GeoService.dateSql("a.reg_day", F) + " " + where;
            screened = "a.scr_ever = 1";
            left = "CASE WHEN a.scr_ever = 0 THEN a.people ELSE 0 END";
        } else {
            screened = "(a.reg = 0 AND " + TbIndicatorService.firstInRange("a", F) + ")";
            left = "CASE WHEN a.reg = 1 THEN a.people WHEN " + screened + " THEN -a.people ELSE 0 END";
        }
        String sql = "SELECT COALESCE(SUM(CASE WHEN a.reg = 1 THEN a.people END), 0) enumerated,\n"
                + "       COALESCE(SUM(CASE WHEN " + screened + " THEN a.people END), 0) reached,\n"
                + "       COALESCE(SUM(" + left + "), 0) total,\n"
                + "       COALESCE(SUM(CASE WHEN a.sex = 'M' THEN " + left + " END), 0) male,\n"
                + "       COALESCE(SUM(CASE WHEN a.sex = 'F' THEN " + left + " END), 0) female,\n"
                + "       COALESCE(SUM(CASE WHEN a.sex = 'T' THEN " + left + " END), 0) trans,\n"
                + "       COALESCE(SUM(CASE WHEN a.sex = 'U' THEN " + left + " END), 0) unknown,\n"
                + "       0 noId,\n"
                + "       COALESCE(SUM(CASE WHEN a.preg = 1 THEN " + left + " END), 0) pregnant,\n"
                + "       COALESCE(SUM(CASE WHEN a.child15 = 1 THEN " + left + " END), 0) children15\n"
                + "FROM " + reporting.table(table) + " a\n"
                + "WHERE 1 = 1 " + where;
        Map<String, Object> row = first(db.iemr(sql, p));
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : List.of("enumerated", "reached", "total", "male", "female", "trans", "unknown", "noId", "pregnant", "children15")) {
            out.put(k, Num.l(get(row, k)));
        }
        return out;
    }

    /**
     * {@link #computeUnscreenedPopulation} from db_reporting: the person's mapping rows that pass the
     * filters, "screened" = a screening row with symptomatic or asymptomatic 'Yes' in the period.
     */
    private List<Map<String, Object>> unscreenedReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        // dateBasis=registration: registered in the period, screened on any date
        String where = reporting.mapWhere(F, "m", p) + " " + Reporting.regDate("m", F);
        String ns = "scr.ben IS NULL";
        String g = "UPPER(IFNULL(m.gender,''))";
        String sql = tpl("""
                SELECT
                  COUNT(DISTINCT m.ben_reg_id) enumerated,
                  COUNT(DISTINCT CASE WHEN scr.ben IS NOT NULL THEN m.ben_reg_id END) reached,
                  COUNT(DISTINCT CASE WHEN ${ns} THEN m.ben_reg_id END) total,
                  COUNT(DISTINCT CASE WHEN ${ns} AND ${g} LIKE 'M%' THEN m.ben_reg_id END) male,
                  COUNT(DISTINCT CASE WHEN ${ns} AND ${g} LIKE 'F%' THEN m.ben_reg_id END) female,
                  COUNT(DISTINCT CASE WHEN ${ns} AND ${g} LIKE 'T%' THEN m.ben_reg_id END) trans,
                  COUNT(DISTINCT CASE WHEN ${ns} AND NOT (${g} LIKE 'M%' OR ${g} LIKE 'F%'
                    OR ${g} LIKE 'T%') THEN m.ben_reg_id END) unknown,
                  0 noId,
                  COUNT(DISTINCT CASE WHEN ${ns} AND ${g} LIKE 'F%' AND b.pregnant = 1 THEN m.ben_reg_id END) pregnant,
                  COUNT(DISTINCT CASE WHEN ${ns} AND m.dob IS NOT NULL AND TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15 THEN m.ben_reg_id END) children15
                FROM ${map} m
                LEFT JOIN ${ben} b ON b.ben_reg_id = m.ben_reg_id
                LEFT JOIN (
                  SELECT DISTINCT sc.ben_reg_id ben
                  FROM ${screen} sc
                  WHERE (sc.sym_yes = 1 OR sc.asym_yes = 1)
                    ${dates}
                ) scr ON scr.ben = m.ben_reg_id
                WHERE 1 = 1 ${where}""",
                "ns", ns, "g", g, "map", reporting.table("tbmja_fact_ben_map"), "ben", reporting.table("tbmja_fact_ben"),
                "screen", reporting.table("tbmja_fact_tb_screen"), "dates", Reporting.screenDate("sc.visit_date", F), "where", where);
        return db.iemr(sql, p);
    }

    /**
     * DB-23 extra: why people were not screened. AMRIT records no such reason (only refusal reasons
     * for X-ray, sputum and MDR/RIF tests), so the list is empty and the response says why.
     */
    public static Map<String, Object> unscreenedReasons() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reasons", List.of());
        m.put("note", "Not recorded in AMRIT: STOP-TB captures refusal reasons only for X-ray, sputum and MDR/RIF tests, "
                + "not a reason for not being screened (absent, migrated, refused).");
        return m;
    }

    // ------------------------------------------------------------------ beneficiary list / summary

    /**
     * DB-22 group / outcome limits on the beneficiary list (alias m = mapping, d = details).
     * Outcomes are counted with the sheet formulas, screening in the period.
     */
    private String listGroupSql(Filters F) {
        List<String> parts = new ArrayList<>();
        if (!F.group.isEmpty()) {
            // PW built directly: replacing "p.ben" would also rewrite p.ben_id inside pregnantExists
            parts.add("AND " + ("PW".equals(F.group)
                    ? "UPPER(IFNULL(d.Gender, '')) LIKE 'F%' AND " + pregnantExists("m.BenRegId")
                    : matrixBucketSql(F.group).replace("p.reg", "m.CreatedDate")
                            .replace("p.gender", "d.Gender").replace("p.dob", "d.DOB")));
        }
        String outcome = F.outcome.isEmpty() && !F.group.isEmpty() ? "scr" : F.outcome;
        if (outcome.isEmpty()) return String.join(" ", parts);
        String screenedIn = tpl("""
                EXISTS (SELECT 1 FROM ${I}.tb_screening sr
                        WHERE sr.ben_reg_id = m.BenRegId AND (sr.deleted = 0 OR sr.deleted IS NULL) ${dates} ${extra})""",
                "dates", Reporting.screenDate("sr.visit_date", F), "extra", "${extra}");
        String symExtra = "AND (sr.sympotomatic = 'Yes' OR sr.asymptomatic = 'Yes')";
        switch (outcome) {
            case "scr" -> parts.add("AND " + screenedIn.replace("${extra}", ""));
            case "sym" -> parts.add("AND " + screenedIn.replace("${extra}", symExtra));
            case "cxr" -> parts.add("AND " + screenedIn.replace("${extra}", "") + tpl("""
                     AND EXISTS (SELECT 1 FROM ${I}.tb_suspected sp WHERE sp.benRegID = m.BenRegId AND sp.chest_xray_result IS NOT NULL)"""));
            case "tn" -> parts.add("AND " + screenedIn.replace("${extra}", "") + tpl("""
                     AND EXISTS (SELECT 1 FROM ${I}.tb_suspected sp WHERE sp.benRegID = m.BenRegId AND sp.sputum_test_result IS NOT NULL)"""));
            case "unscreened" -> parts.add("AND NOT " + screenedIn.replace("${extra}", symExtra));
            // follow-up lists are built on db_reporting's follow-up flags only
            case "noSputum", "noCxr", "noNaat", "noDrtbTx", "noTx" -> throw new com.iemr.tbmja.web.PageSupport.ApiError(503, "reporting-not-ready");
            default -> throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-outcome");
        }
        return String.join(" ", parts);
    }

    public Map<String, Object> beneficiaryList(String q, int page, int size, Filters F) {
        boolean byGroup = !F.group.isEmpty() || !F.outcome.isEmpty();
        // A matrix / unscreened click lists people by screening date, not by registration date.
        Filters scopeF = F;
        // dateBasis=registration keeps from / to on the registration date, the outcome then on any screening date
        if (byGroup && !Reporting.byRegistration(F)) {
            scopeF = F.copy();
            scopeF.from = "";
            scopeF.to = "";
        }
        RegScope scope = beneficiaryScope(scopeF);
        Limits.Window win = Limits.pageWindow(page, size, Limits.EXPORT_PAGE, Limits.BENEFICIARIES);
        String qq = q == null ? "" : q;
        if (qq.isEmpty()) {
            // No name search: the page is taken from db_reporting, the names of just its rows from db_identity.
            Filters pageF = scopeF;
            Map<String, Object> fast = reporting.attempt("beneficiaryList.page",
                    () -> beneficiaryListReporting(F, pageF, win, byGroup));
            if (fast != null) return fast;
        } else {
            Filters pageF = scopeF;
            Map<String, Object> fast = reporting.attempt("beneficiaryList.search",
                    () -> beneficiarySearchReporting(qq, F, pageF, win, byGroup));
            if (fast != null) return fast;
        }
        try {
            Map<String, Object> p = scope.geo().paramsCopy();
            if (!F.from.isEmpty()) p.put("from", F.from);
            if (!F.to.isEmpty()) p.put("to", F.to);
            String where = !qq.isEmpty()
                    ? """
                    AND (
                               d.FirstName LIKE :q OR d.MiddleName LIKE :q OR d.LastName LIKE :q
                               OR CONCAT_WS(' ', d.FirstName, d.MiddleName, d.LastName) LIKE :q
                               OR CAST(m.BenRegId AS CHAR) LIKE :q
                               OR ad.PermVillage LIKE :q
                             )"""
                    : "";
            if (!qq.isEmpty()) p.put("q", "%" + qq.replaceAll("[%_]", "") + "%");
            String fromWhere = scope.fromWhere() + " " + where + " " + (byGroup ? listGroupSql(F) : "");
            // No name search and no matrix group: the total is the registered count, ready in db_reporting.
            Map<String, Object> countRow = qq.isEmpty() && !byGroup
                    ? reporting.attempt("beneficiaryList.count", () -> registeredCountReporting(F))
                    : null;
            if (countRow == null) countRow = first(db.identity("SELECT COUNT(DISTINCT m.BenRegId) AS total " + fromWhere, p));
            Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
            List<Map<String, Object>> raw = db.identity(tpl("""
                    SELECT m.BenRegId id, d.FirstName, d.MiddleName, d.LastName, d.Gender, d.DOB,
                                  ad.PermVillage village, ad.PermVillageId villageId, ad.PermDistrict district,
                                  COALESCE(d.CreatedDate, m.CreatedDate) CreatedDate, m.CreatedDate RegDate,
                                  (SELECT DATE_FORMAT(MAX(sr.visit_date), '%Y-%m-%d') FROM ${I}.tb_screening sr
                                    WHERE sr.ben_reg_id = m.BenRegId AND (sr.deleted = 0 OR sr.deleted IS NULL)) screeningDate
                           ${fromWhere}
                           ORDER BY COALESCE(d.CreatedDate, m.CreatedDate) DESC, m.BenRegId DESC
                           LIMIT ${size} OFFSET ${offset}""",
                    "fromWhere", fromWhere, "size", meta.get("size"), "offset", meta.get("offset")), p);
            return listPage(raw, meta);
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("beneficiaryList", err);
        }
    }

    /** The list response: the page's rows with their TB columns, dates as ISO text, then the paging keys. */
    private Map<String, Object> listPage(List<Map<String, Object>> raw, Map<String, Object> meta) {
        return listPage(raw, meta, false);
    }

    private Map<String, Object> listPage(List<Map<String, Object>> raw, Map<String, Object> meta, boolean nightlyTb) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : raw) rows.add(cs(r));
        if (nightlyTb || db.readsReporting()) attachTbColumnsReporting(rows);
        else attachTbColumns(rows);
        List<Map<String, Object>> outRows = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> o = new LinkedHashMap<>();
            r.forEach((k, v) -> o.put(k, isTemporal(v) ? isoJs(v) : v));
            outRows.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", outRows);
        out.putAll(meta);
        return out;
    }

    /** Ids per IN list when the names / screening dates of a page are read (an export page holds 50,000). */
    private static final int LIST_CHUNK = 1000;

    /**
     * {@link #beneficiaryList} without a name search, from db_reporting. The total and one page of mapping rows
     * come from tbmja_fact_ben_map in the live order (sort_date = COALESCE(details.CreatedDate,
     * mapping.CreatedDate), index ix_map_sort), so no request sorts or counts the identity tables. Only the
     * names of the page's rows are then read from db_identity, by primary key; the last screening date comes
     * from tbmja_fact_tb_screen. Same rows, order and total as the live query.
     */
    private Map<String, Object> beneficiaryListReporting(Filters F, Filters scopeF, Limits.Window win, boolean byGroup) {
        Map<String, Object> p = new LinkedHashMap<>();
        String fromWhere = reportingListFrom(scopeF, p) + (byGroup ? " " + listGroupReporting(F, p) : "");
        Map<String, Object> countRow = byGroup || Reporting.byScreening(scopeF)
                ? first(db.iemr("SELECT COUNT(DISTINCT m.ben_reg_id) AS total\n" + fromWhere, p))
                : registeredCountReporting(scopeF);
        Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
        List<Map<String, Object>> keys = db.iemr("SELECT m.ben_reg_id, m.details_id, m.gender, m.dob, m.perm_village,\n"
                + "       m.village_id, m.perm_district, m.sort_date, m.first_name, m.middle_name, m.last_name,\n"
                + "       m.tu_id, m.team_van_id, m.team_name, m.created_date\n" + fromWhere
                + "\nORDER BY m.sort_date DESC, m.ben_reg_id DESC, m.id DESC\nLIMIT " + meta.get("size") + " OFFSET " + meta.get("offset"), p);

        Set<Object> benIds = new LinkedHashSet<>();
        for (Map<String, Object> k : keys) benIds.add(Num.l(k.get("ben_reg_id")));
        Map<Long, Object> screened = lastScreening(benIds);
        return listPage(addTbUnitNames(listRows(keys, screened)), meta, true);
    }

    /** List rows (the live query's columns) from tbmja_fact_ben_map rows and their last screening dates. */
    private static List<Map<String, Object>> listRows(List<Map<String, Object>> keys, Map<Long, Object> screened) {
        List<Map<String, Object>> raw = new ArrayList<>();
        for (Map<String, Object> k : keys) {
            // no live details row: the live LEFT JOIN gives no name, sex or birth date
            boolean det = k.get("details_id") != null;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", k.get("ben_reg_id"));
            r.put("FirstName", det ? k.get("first_name") : null);
            r.put("MiddleName", det ? k.get("middle_name") : null);
            r.put("LastName", det ? k.get("last_name") : null);
            r.put("Gender", det ? k.get("gender") : null);
            r.put("DOB", det ? k.get("dob") : null);
            r.put("village", k.get("perm_village"));
            r.put("villageId", k.get("village_id"));
            r.put("district", k.get("perm_district"));
            r.put("CreatedDate", k.get("sort_date"));
            // registration date: the list age is on it, as every dashboard age
            r.put("RegDate", k.get("created_date"));
            r.put("screeningDate", screened.get(Num.l(k.get("ben_reg_id"))));
            // TB unit of the address village, and the camp team (van) that registered the person
            r.put("tuId", k.get("tu_id"));
            r.put("blockTeamId", k.get("team_van_id"));
            r.put("blockTeam", k.get("team_name"));
            raw.add(r);
        }
        return raw;
    }

    /** tbUnit: the Nikshay TB unit name of each row's tuId (null with no tuId). */
    private List<Map<String, Object>> addTbUnitNames(List<Map<String, Object>> raw) {
        Set<Object> tus = new LinkedHashSet<>();
        for (Map<String, Object> r : raw) if (r.get("tuId") != null) tus.add(Num.l(r.get("tuId")));
        Map<Long, Object> names = new HashMap<>();
        for (List<Object> part : chunks(new ArrayList<>(tus))) {
            Map<String, Object> q = new LinkedHashMap<>();
            for (Map<String, Object> t : db.iemr("SELECT NikshayTUID id, MAX(TUName) name FROM " + db.iemrDb()
                    + ".m_nikshay_tu WHERE " + idIn(part, "NikshayTUID", q, "u") + " GROUP BY NikshayTUID", q)) {
                names.put(Num.l(t.get("id")), t.get("name"));
            }
        }
        for (Map<String, Object> r : raw) {
            Object tu = r.get("tuId");
            r.put("tbUnit", tu == null ? null : names.get(Num.l(tu)));
            // always sent: "Not available" when there is no value
            for (String k : List.of("tuId", "tbUnit", "blockTeam", "blockTeamId")) {
                if (r.get(k) == null) r.put(k, NA);
            }
        }
        return raw;
    }

    /** Last screening date (yyyy-MM-dd) per person, from tbmja_fact_tb_screen. */
    private Map<Long, Object> lastScreening(Set<Object> benIds) {
        Map<Long, Object> screened = new HashMap<>();
        for (List<Object> part : chunks(new ArrayList<>(benIds))) {
            Map<String, Object> q = new LinkedHashMap<>();
            for (Map<String, Object> r : db.iemr("SELECT ben_reg_id, DATE_FORMAT(MAX(visit_date), '%Y-%m-%d') d FROM "
                    + reporting.table("tbmja_fact_tb_screen") + " WHERE " + idIn(part, "ben_reg_id", q, "b")
                    + " GROUP BY ben_reg_id", q)) {
                screened.put(Num.l(r.get("ben_reg_id")), r.get("d"));
            }
        }
        return screened;
    }

    /**
     * {@link #beneficiaryList} with a name search, from db_reporting: the live search (first / middle / last
     * name, full name, id or village LIKE %q%) on tbmja_fact_ben_map's name columns, same area, order and total.
     */
    private Map<String, Object> beneficiarySearchReporting(String q, Filters F, Filters scopeF, Limits.Window win, boolean byGroup) {
        Map<String, Object> p = new LinkedHashMap<>();
        String fromWhere = reportingListFrom(scopeF, p)
                + "\n  AND (m.first_name LIKE :q OR m.middle_name LIKE :q OR m.last_name LIKE :q"
                + " OR CONCAT_WS(' ', m.first_name, m.middle_name, m.last_name) LIKE :q"
                + " OR CAST(m.ben_reg_id AS CHAR) LIKE :q OR m.perm_village LIKE :q)"
                + (byGroup ? " " + listGroupReporting(F, p) : "");
        p.put("q", "%" + q.replaceAll("[%_]", "") + "%");
        Map<String, Object> countRow = first(db.iemr("SELECT COUNT(DISTINCT m.ben_reg_id) AS total\n" + fromWhere, p));
        Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), get(countRow, "total"));
        List<Map<String, Object>> keys = db.iemr("SELECT m.ben_reg_id, m.details_id, m.gender, m.dob, m.perm_village,\n"
                + "       m.village_id, m.perm_district, m.sort_date, m.first_name, m.middle_name, m.last_name,\n"
                + "       m.tu_id, m.team_van_id, m.team_name, m.created_date\n" + fromWhere
                + "\nORDER BY m.sort_date DESC, m.ben_reg_id DESC, m.id DESC\nLIMIT " + meta.get("size") + " OFFSET " + meta.get("offset"), p);
        Set<Object> benIds = new LinkedHashSet<>();
        for (Map<String, Object> k : keys) benIds.add(Num.l(k.get("ben_reg_id")));
        return listPage(addTbUnitNames(listRows(keys, lastScreening(benIds))), meta, true);
    }

    private static List<List<Object>> chunks(List<Object> ids) {
        List<List<Object>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += LIST_CHUNK) out.add(ids.subList(i, Math.min(ids.size(), i + LIST_CHUNK)));
        return out;
    }

    /**
     * {@link #listGroupSql} on db_reporting: the matrix group on the mapping row's sex / birth date (pregnant =
     * tbmja_fact_ben.pregnant), the outcome on tbmja_fact_tb_screen in the period and tbmja_fact_ben's X-ray /
     * Truenat flags (chest_xray_result / sputum_test_result filled).
     */
    String listGroupReporting(Filters F, Map<String, Object> p) {
        String ben = reporting.table("tbmja_fact_ben");
        List<String> parts = new ArrayList<>();
        if (!F.group.isEmpty()) {
            parts.add("AND " + ("PW".equals(F.group)
                    ? "UPPER(IFNULL(m.gender, '')) LIKE 'F%' AND EXISTS (SELECT 1 FROM " + ben
                            + " pb WHERE pb.ben_reg_id = m.ben_reg_id AND pb.pregnant = 1)"
                    : matrixBucketSql(F.group).replace("p.reg", "m.created_date")
                            .replace("p.gender", "m.gender").replace("p.dob", "m.dob")));
        }
        String outcome = F.outcome.isEmpty() && !F.group.isEmpty() ? "scr" : F.outcome;
        if (outcome.isEmpty()) return String.join(" ", parts);
        if (!F.from.isEmpty()) p.put("from", F.from);
        if (!F.to.isEmpty()) p.put("to", F.to);
        String screened = "EXISTS (SELECT 1 FROM " + reporting.table("tbmja_fact_tb_screen") + " sr WHERE sr.ben_reg_id = m.ben_reg_id "
                + Reporting.screenDate("sr.visit_date", F) + "%s)";
        String sym = " AND (sr.sym_yes = 1 OR sr.asym_yes = 1)";
        String flag = " AND EXISTS (SELECT 1 FROM " + ben + " fb WHERE fb.ben_reg_id = m.ben_reg_id AND fb.%s = 1)";
        switch (outcome) {
            case "scr" -> parts.add("AND " + screened.formatted(""));
            case "sym" -> parts.add("AND " + screened.formatted(sym));
            case "cxr" -> parts.add("AND " + screened.formatted("") + flag.formatted("cxr"));
            case "tn" -> parts.add("AND " + screened.formatted("") + flag.formatted("tested"));
            case "unscreened" -> parts.add("AND NOT " + screened.formatted(sym));
            case "noSputum", "noCxr", "noNaat", "noDrtbTx", "noTx" -> {
                // follow-up lists (TbIndicatorService.GAPS): screened in the period and stuck at the step
                String fb = "EXISTS (SELECT 1 FROM " + ben + " fb WHERE fb.ben_reg_id = m.ben_reg_id AND %s)";
                String presumptive = "(" + screened.formatted(" AND sr.sym_yes = 1") + " OR " + fb.formatted("fb.xpres = 1") + ")";
                parts.add("AND " + screened.formatted("") + switch (outcome) {
                    case "noSputum" -> " AND " + presumptive + " AND " + fb.formatted("fb.sput = 0");
                    case "noCxr" -> " AND " + presumptive + " AND " + fb.formatted("fb.cxrd = 0");
                    case "noNaat" -> " AND " + fb.formatted("fb.sput = 1 AND fb.naat = 0");
                    case "noTx" -> " AND " + fb.formatted("fb.pos = 1 AND fb.tx = 0");
                    default -> " AND " + fb.formatted("fb.drtb = 1 AND fb.tx = 0");
                });
            }
            default -> throw new com.iemr.tbmja.web.PageSupport.ApiError(400, "bad-outcome");
        }
        return String.join(" ", parts);
    }

    public Map<String, Object> beneficiarySummary(Filters F) {
        return cache.filterMap(CACHE_NS + "ben-summary", F, () -> computeBeneficiarySummary(F));
    }

    private Map<String, Object> computeBeneficiarySummary(Filters F) {
        RegScope scope = beneficiaryScope(F);
        Map<String, Object> empty = params("registered", 0L, "pending", 0L, "male", 0L, "female", 0L, "trans", 0L,
                "unknown", 0L, "screened", 0L, "cxr", 0L, "truenat", 0L, "tbDx", 0L);
        try {
            String sql = """
                    SELECT COUNT(DISTINCT CASE WHEN UPPER(IFNULL(d.Gender,'')) LIKE 'M%' THEN m.BenRegId END) male,
                                COUNT(DISTINCT CASE WHEN UPPER(IFNULL(d.Gender,'')) LIKE 'F%' THEN m.BenRegId END) female,
                                COUNT(DISTINCT CASE WHEN UPPER(IFNULL(d.Gender,'')) LIKE 'T%' THEN m.BenRegId END) trans,
                                COUNT(DISTINCT CASE WHEN d.Gender IS NULL OR d.Gender = '' OR (
                                  UPPER(d.Gender) NOT LIKE 'M%' AND UPPER(d.Gender) NOT LIKE 'F%' AND UPPER(d.Gender) NOT LIKE 'T%'
                                ) THEN m.BenRegId END) unknown
                             """ + scope.fromWhere();
            List<Object> all = Par.all(
                    () -> {
                        List<Map<String, Object>> fast = reporting.attempt("beneficiarySummary", () -> genderReporting(F));
                        return fast != null ? fast : db.identity(sql, scope.geo().params());
                    },
                    () -> screeningOutcomes(F),
                    () -> coverageCounts(F));
            @SuppressWarnings("unchecked")
            Map<String, Object> row = first((List<Map<String, Object>>) all.get(0));
            Map<String, Object> outcomes = asMap(all.get(1));
            Map<String, Object> cover = asMap(all.get(2));
            return params(
                    "registered", get(cover, "registered"),
                    "pending", get(cover, "pending"),
                    "male", Num.l(get(row, "male")),
                    "female", Num.l(get(row, "female")),
                    "trans", Num.l(get(row, "trans")),
                    "unknown", Num.l(get(row, "unknown")),
                    "screened", get(cover, "screened"),
                    "cxr", get(outcomes, "cxr"),
                    "truenat", get(outcomes, "truenat"),
                    "tbDx", get(outcomes, "tbDx"));
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("beneficiarySummary", err);
        }
    }

    /** Registered people by sex (beneficiary summary) from db_reporting. */
    private List<Map<String, Object>> genderReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String agg = regAggFrom(F, p);
        if (agg != null) {
            return db.iemr("SELECT COALESCE(SUM(CASE WHEN a.sex = 'M' THEN a.people END), 0) male,\n"
                    + "       COALESCE(SUM(CASE WHEN a.sex = 'F' THEN a.people END), 0) female,\n"
                    + "       COALESCE(SUM(CASE WHEN a.sex = 'T' THEN a.people END), 0) trans,\n"
                    + "       COALESCE(SUM(CASE WHEN a.sex = 'U' THEN a.people END), 0) unknown\n" + agg, p);
        }
        p.clear();
        String g = "UPPER(IFNULL(m.gender,''))";
        return db.iemr("SELECT COUNT(DISTINCT CASE WHEN " + g + " LIKE 'M%' THEN m.ben_reg_id END) male,\n"
                + "       COUNT(DISTINCT CASE WHEN " + g + " LIKE 'F%' THEN m.ben_reg_id END) female,\n"
                + "       COUNT(DISTINCT CASE WHEN " + g + " LIKE 'T%' THEN m.ben_reg_id END) trans,\n"
                + "       COUNT(DISTINCT CASE WHEN NOT (" + g + " LIKE 'M%' OR " + g + " LIKE 'F%' OR " + g + " LIKE 'T%')"
                + " THEN m.ben_reg_id END) unknown\n"
                + reportingRegFrom(F, "", p), p);
    }

    /** Registered people in the area and period (the beneficiary list total) from db_reporting. */
    private Map<String, Object> registeredCountReporting(Filters F) {
        Map<String, Object> p = new LinkedHashMap<>();
        String agg = regAggFrom(F, p);
        if (agg != null) return first(db.iemr("SELECT COALESCE(SUM(a.people), 0) AS total\n" + agg, p));
        p.clear();
        return first(db.iemr("SELECT COUNT(DISTINCT m.ben_reg_id) AS total\n" + reportingRegFrom(F, "", p), p));
    }

    private static String idIn(List<?> ids, String col, Map<String, Object> params, String prefix) {
        return col + " IN (" + inList(ids, prefix, params) + ")";
    }

    /** Map keyed by the exact person id ({@link #idOut}: a Long, never a rounded double), first row per id wins. */
    private Map<Object, Map<String, Object>> latestByBen(String sql, List<Object> ids, String idCol) {
        Map<Object, Map<String, Object>> map = new HashMap<>();
        // In chunks: an export page holds 50,000 people, and an IN list that long makes MySQL read the whole
        // table instead of the index. A person's rows are all in one chunk, so "newest row per person" holds.
        for (List<Object> part : chunks(ids)) {
            Map<String, Object> p = new LinkedHashMap<>();
            String full = sql + " AND " + idIn(part, idCol, p, "i") + " ORDER BY id DESC LIMIT " + (part.size() * 5);
            List<Map<String, Object>> rows = NativeQueryRepository.checked("beneficiary.latestByBen", () -> db.iemr(full, p));
            for (Map<String, Object> r : rows) {
                Object id = idOut(r.get(idCol));
                if (!map.containsKey(id)) map.put(id, cs(r));
            }
        }
        return map;
    }

    private static String cxrLabel(Map<String, Object> diag, Map<String, Object> sus) {
        String res = jsTrim(jsStr(or(pick(diag, "digital_chest_xray_result"), pick(sus, "chest_xray_result"), "")));
        boolean done = truthy(or(flag(get(diag, "is_digital_chest_xray_conducted")), flag(get(sus, "is_chest_xray_done")), !res.isEmpty()));
        if (!res.isEmpty()) {
            CxrClass c = cxrClass(res);
            if (c == CxrClass.SUGGESTIVE) return ST_SUGGESTIVE;
            if (c == CxrClass.NOT_SUGGESTIVE) return ST_NOT_SUGGESTIVE;
            if (c == CxrClass.NORMAL) return ST_NORMAL;
            if (c == CxrClass.INVALID) return "AI invalid result";
            return res;
        }
        return done ? "Done" : "Not done";
    }

    private static String tnLabel(Map<String, Object> diag, Map<String, Object> sus, Map<String, Object> screening) {
        String res = jsTrim(jsStr(or(pick(diag, "truenat_result"), pick(sus, "sputum_test_result"), "")));
        boolean done = truthy(or(flag(get(diag, "is_truenat_conducted")), !res.isEmpty()));
        if (!res.isEmpty()) {
            Boolean pos = mtbPositive(res);
            if (Boolean.TRUE.equals(pos)) return "MTB detected";
            if (Boolean.FALSE.equals(pos)) return "Not detected";
            return res;
        }
        if (done) return "Done";
        if (!isPresumptive(screening)) return "Not indicated";
        return "Not done";
    }

    private void attachTbColumns(List<Map<String, Object>> rows) {
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            // exact: an 18-digit id rounded through a double would query (and attach) another person's rows
            double n = toNumU(r.get("id"));
            if (n != 0 && !Double.isNaN(n)) ids.add(idOut(r.get("id")));
        }
        if (ids.isEmpty()) return;
        String I = db.iemrDb();
        List<Object> all = Par.all(
                () -> latestByBen(
                        "SELECT ben_reg_id, is_digital_chest_xray_conducted, digital_chest_xray_result, is_truenat_conducted, truenat_result, id\n"
                                + "       FROM " + I + ".tb_stoptb_diagnostics WHERE deleted = 0",
                        ids, "ben_reg_id"),
                () -> latestByBen(
                        "SELECT ben_reg_id, sympotomatic, id FROM " + I + ".tb_screening WHERE deleted = 0",
                        ids, "ben_reg_id"),
                () -> NativeQueryRepository.checked("beneficiary.suspected", () -> latestByBen(
                        "SELECT COALESCE(benRegID, ben_id) benRegID, is_tb_confirmed, is_confirmed, sputum_test_result, chest_xray_result, is_chest_xray_done, id\n"
                                + "       FROM " + I + ".tb_suspected WHERE 1 = 1",
                        ids, "benRegID")),
                () -> NativeQueryRepository.checked("beneficiary.confirmed", () -> latestByBen(
                        "SELECT benRegID, id FROM " + I + ".tb_confirmed_cases WHERE 1 = 1",
                        ids, "benRegID")),
                () -> NativeQueryRepository.checked("beneficiary.stopTbVisit", () -> latestByBen(
                        "SELECT BeneficiaryRegID, VisitCategory, BenVisitID id\n"
                                + "       FROM " + I + ".t_benvisitdetail\n"
                                + "       WHERE (Deleted = 0 OR Deleted IS NULL)\n"
                                + "         AND LOWER(IFNULL(VisitCategory,'')) LIKE '%stop%tb%'",
                        ids, "BeneficiaryRegID")));
        labelTbColumns(rows, idMap(all.get(0)), idMap(all.get(1)), idMap(all.get(2)), idMap(all.get(3)), idMap(all.get(4)));
    }

    /**
     * {@link #attachTbColumns} from db_reporting.tbmja_fact_ben_tb (each person's newest row of the five tables,
     * as of the nightly run): rebuilt as the same row maps, then labelled by the same code. Used for exports.
     */
    private void attachTbColumnsReporting(List<Map<String, Object>> rows) {
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            // exact: an 18-digit id rounded through a double would query (and attach) another person's rows
            double n = toNumU(r.get("id"));
            if (n != 0 && !Double.isNaN(n)) ids.add(idOut(r.get("id")));
        }
        Map<Object, Map<String, Object>> diags = new HashMap<>(), screens = new HashMap<>(), sus = new HashMap<>(),
                conf = new HashMap<>(), visits = new HashMap<>();
        for (List<Object> part : chunks(ids)) {
            Map<String, Object> q = new LinkedHashMap<>();
            for (Map<String, Object> t : db.iemr("SELECT * FROM " + reporting.table("tbmja_fact_ben_tb") + " WHERE "
                    + idIn(part, "ben_reg_id", q, "t"), q)) {
                Object ben = t.get("ben_reg_id");
                Object key = idOut(ben);
                if (t.get("d_id") != null) diags.put(key, row("ben_reg_id", ben, "is_digital_chest_xray_conducted", t.get("d_cxr_done"),
                        "digital_chest_xray_result", t.get("d_cxr_result"), "is_truenat_conducted", t.get("d_tn_done"),
                        "truenat_result", t.get("d_tn_result"), "id", t.get("d_id")));
                if (t.get("s_id") != null) screens.put(key, row("ben_reg_id", ben, "sympotomatic", t.get("s_sym"), "id", t.get("s_id")));
                if (t.get("p_id") != null) sus.put(key, row("benRegID", ben, "is_tb_confirmed", t.get("p_is_tb_confirmed"),
                        "is_confirmed", t.get("p_is_confirmed"), "sputum_test_result", t.get("p_sputum"),
                        "chest_xray_result", t.get("p_cxr"), "is_chest_xray_done", t.get("p_cxr_done"), "id", t.get("p_id")));
                if (t.get("c_id") != null) conf.put(key, row("benRegID", ben, "id", t.get("c_id")));
                if (t.get("v_id") != null) visits.put(key, row("BeneficiaryRegID", ben, "VisitCategory", t.get("v_category"), "id", t.get("v_id")));
            }
        }
        labelTbColumns(rows, diags, screens, sus, conf, visits);
    }

    /** An ordered row map from key / value pairs (values may be null). */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /** The cxr / tn / status / ageSex columns of each list row from the person's newest rows. */
    private void labelTbColumns(List<Map<String, Object>> rows, Map<Object, Map<String, Object>> diags,
                                Map<Object, Map<String, Object>> screens, Map<Object, Map<String, Object>> susRows,
                                Map<Object, Map<String, Object>> confRows, Map<Object, Map<String, Object>> visitRows) {
        for (Map<String, Object> r : rows) {
            Object id = idOut(r.get("id"));
            Map<String, Object> diag = diags.get(id);
            Map<String, Object> screening = screens.get(id);
            Map<String, Object> sus = susRows.get(id);
            Map<String, Object> conf = confRows.get(id);
            Map<String, Object> visit = visitRows.get(id);
            if (diag == null && screening == null && sus == null && conf == null && visit == null) {
                r.put("cxr", "—");
                r.put("tn", "—");
                r.put("status", "Not screened");
            } else {
                r.put("cxr", cxrLabel(diag, sus));
                r.put("tn", tnLabel(diag, sus, screening));
                r.put("status", caseStatus(conf, sus, diag, screening != null ? screening : visit));
            }
            Integer age = ageFromDob(r.get("DOB"), r.get("RegDate"));
            Object sex = or(sexLabel(r.get("Gender")), r.get("Gender"), "—");
            r.put("ageSex", age == null ? sex : (age < 1 ? "<1" : String.valueOf(age)) + " yrs · " + jsStr(sex));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Map<String, Object>> idMap(Object o) {
        return o instanceof Map<?, ?> ? (Map<Object, Map<String, Object>>) o : new HashMap<>();
    }

    private static String inList(List<?> ids, String prefix, Map<String, Object> params) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String k = prefix + i;
            params.put(k, ids.get(i));
            out.add(":" + k);
        }
        return String.join(",", out);
    }

    private Map<String, Object> latestPhyRow(String table, List<Object> benIds, List<Object> visitIds, List<Object> visitCodes) {
        Map<String, Object> p = new LinkedHashMap<>();
        List<String> parts = new ArrayList<>();
        if (!benIds.isEmpty()) parts.add("BeneficiaryRegID IN (" + inList(benIds, "b", p) + ")");
        if (!visitIds.isEmpty()) parts.add("BenVisitID IN (" + inList(visitIds, "v", p) + ")");
        if (!visitCodes.isEmpty()) parts.add("VisitCode IN (" + inList(visitCodes, "c", p) + ")");
        if (parts.isEmpty()) return null;
        String sql = tpl("""
                SELECT * FROM ${I}.${table}
                     WHERE (${parts})
                       AND (Deleted = 0 OR Deleted IS NULL)
                     ORDER BY ID DESC
                     LIMIT 1""", "table", table, "parts", String.join(" OR ", parts));
        return cs(first(NativeQueryRepository.optional("beneficiary.phy." + table, () -> db.iemr(sql, p), List.of())));
    }

    // ------------------------------------------------------------------ beneficiary profile

    private record Card(Map<String, Object> details, Map<String, Object> address, Map<String, Object> contacts,
                        Map<String, Object> screening, Map<String, Object> diag, Map<String, Object> sus,
                        Map<String, Object> conf, Map<String, Object> vitals, Map<String, Object> anth,
                        Map<String, Object> exam, Map<String, Object> abha, Map<String, Object> visit,
                        Map<String, Object> refer, Map<String, Object> household, Map<String, Object> cxrAi,
                        List<Map<String, Object>> truenatDevices, Map<String, Object> geo,
                        List<Map<String, Object>> documents, Map<String, Map<String, Object>> results,
                        List<Map<String, Object>> contactForms, List<Map<String, Object>> tptForms) { }

    /** Dynamic forms (FLW-API t_dynamic_form.formUuid) shown under household / contact tracing. */
    static final List<String> CONTACT_FORMS = List.of("COMMUNITY_CONTACT_TRACING", "OCCUPATION_CONTACT_TRACING", "CONTACT_FOLLOW_UP");
    static final List<String> TPT_FORMS = List.of("TPT_FOLLOW_UP");
    private static final Map<String, String> FORM_TITLES = Map.of(
            "COMMUNITY_CONTACT_TRACING", "Community contact tracing",
            "OCCUPATION_CONTACT_TRACING", "Occupational contact tracing",
            "CONTACT_FOLLOW_UP", "Contact follow-up (incl. Cy-TB)",
            "TPT_FOLLOW_UP", "TPT follow-up");

    /**
     * Beneficiary ids plus the STOP-TB beneficiary ids (tb_suspected.ben_id) they map to. Diagnostic orders,
     * results, documents and dynamic-form responses are keyed by that ben_id, not by BenRegId.
     */
    /**
     * The table a profile lookup reads: the source table, or its denormalised copy in db_reporting
     * (ReportingProfileSql: same column names and types, only the rows and columns the profile shows).
     */
    private String tbSrc(String table) {
        if (!db.readsReporting()) return db.iemrDb() + "." + table;
        return reporting.table(switch (table) {
            case "tb_suspected" -> "tbmja_fact_tb_suspected";
            case "tb_diagnostic_result" -> "tbmja_fact_tb_result";
            case "tb_diagnostic_document" -> "tbmja_fact_tb_document";
            default -> throw new IllegalArgumentException("no reporting table for " + table);
        });
    }

    /** i_householddetails, or its copy with the columns the screens read (tbmja_dim_household). */
    public String householdTable() {
        return db.readsReporting() ? reporting.table("tbmja_dim_household") : db.identityDb() + ".i_householddetails";
    }

    private List<Object> withStopTbIds(List<Object> benIds) {
        Set<Object> idSet = new LinkedHashSet<>();
        for (Object id : benIds == null ? List.of() : benIds) {
            if (id == null || "".equals(id)) continue;
            idSet.add(normId(id));
        }
        if (idSet.isEmpty()) return List.of();
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(new ArrayList<>(idSet), "a", p);
        List<Map<String, Object>> extra = NativeQueryRepository.optional("profile.stopTbIds", () -> db.iemr(tpl("""
                SELECT DISTINCT ben_id FROM ${SUS}
                     WHERE (benRegID IN (${ph}) OR ben_id IN (${ph})) AND ben_id IS NOT NULL""", "ph", ph, "SUS", tbSrc("tb_suspected")), p), List.of());
        for (Map<String, Object> r : extra == null ? List.<Map<String, Object>>of() : extra) {
            Object b = r.get("ben_id");
            if (b != null) idSet.add(normId(b));
        }
        // the AMRIT BeneficiaryID of each BenRegId (m_beneficiaryregidmapping, as the clinical assessment module
        // links it): MMU-API keys documents, results and forms by it, and tb_suspected.benRegID can be blank
        List<Map<String, Object>> amrit = NativeQueryRepository.optional("profile.amritIds", () -> db.iemr(
                "SELECT DISTINCT BeneficiaryID FROM " + regIdSrc() + " WHERE BenRegId IN (" + ph + ") AND BeneficiaryID IS NOT NULL",
                p), List.of());
        for (Map<String, Object> r : amrit == null ? List.<Map<String, Object>>of() : amrit) {
            Object b = r.get("BeneficiaryID");
            if (b != null) idSet.add(normId(b));
        }
        return new ArrayList<>(idSet);
    }

    /** m_beneficiaryregidmapping, or its copy of the ids the profile's documents, results and forms use. */
    private String regIdSrc() {
        return db.readsReporting() ? reporting.table("tbmja_fact_ben_regid") : db.identityDb() + ".m_beneficiaryregidmapping";
    }

    /**
     * DIGIPIN and GPS from STOP-TB registration: i_beneficiarydetails_rmnch (latitude / longitude / digipin),
     * else the beneficiary's household (i_householddetails gpsLatitude / gpsLongitude / digipin).
     */
    private Map<String, Object> loadGeo(List<Object> benIds) {
        if (benIds == null || benIds.isEmpty()) return null;
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(benIds, "g", p);
        // A beneficiary can have several rmnch rows (later edits may leave GPS blank): newest non-empty value wins.
        return cs(first(NativeQueryRepository.optional("profile.geo", () -> db.identity(tpl("""
                SELECT (SELECT rm.digipin FROM ${D}.i_beneficiarydetails_rmnch rm
                             WHERE rm.BeneficiaryRegID IN (${ph}) AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                               AND NULLIF(TRIM(rm.digipin), '') IS NOT NULL
                             ORDER BY rm.beneficiaryDetails_RmnchId DESC LIMIT 1) digipin,
                       g.lat, g.lng,
                       (SELECT h.digipin FROM ${D}.i_householddetails h WHERE h.houseoldId = hh.houseoldId
                             AND NULLIF(TRIM(h.digipin), '') IS NOT NULL ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhDigipin,
                       (SELECT h.gpsLatitude FROM ${D}.i_householddetails h WHERE h.houseoldId = hh.houseoldId
                             AND h.gpsLatitude IS NOT NULL AND h.gpsLongitude IS NOT NULL
                             ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhLat,
                       (SELECT h.gpsLongitude FROM ${D}.i_householddetails h WHERE h.houseoldId = hh.houseoldId
                             AND h.gpsLatitude IS NOT NULL AND h.gpsLongitude IS NOT NULL
                             ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhLng
                     FROM (SELECT 1 one) x
                     LEFT JOIN (SELECT COALESCE(rm.latitude, rm.gpsLatitude) lat, COALESCE(rm.longitude, rm.gpsLongitude) lng
                                  FROM ${D}.i_beneficiarydetails_rmnch rm
                                  WHERE rm.BeneficiaryRegID IN (${ph}) AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                                    AND COALESCE(rm.latitude, rm.gpsLatitude) IS NOT NULL
                                    AND COALESCE(rm.longitude, rm.gpsLongitude) IS NOT NULL
                                  ORDER BY rm.beneficiaryDetails_RmnchId DESC LIMIT 1) g ON 1 = 1
                     LEFT JOIN (SELECT rm.houseoldId FROM ${D}.i_beneficiarydetails_rmnch rm
                                  WHERE rm.BeneficiaryRegID IN (${ph}) AND rm.houseoldId IS NOT NULL
                                    AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                                  ORDER BY rm.beneficiaryDetails_RmnchId DESC LIMIT 1) hh ON 1 = 1""", "ph", ph), p), List.of())));
    }

    /** Document types the X-ray viewer shows (BRD DB-25 "X-ray image viewer"): the image and the AI heatmap. */
    private static final String XRAY_IMAGE_TYPES = "'XRAY_CHEST', 'XRAY_CHEST_ANNOTATED'";

    /**
     * Chest X-ray images of the beneficiary (tb_diagnostic_document): the captured image (DICOM / PNG) and
     * the AI heatmap. CAD and Truenat PDF reports are not part of DB-25 and are left out. {@code s3_path}
     * is set once MMU-API has uploaded the file to central S3.
     */
    private List<Map<String, Object>> loadDocuments(List<Object> stopTbIds) {
        if (stopTbIds == null || stopTbIds.isEmpty()) return List.of();
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(stopTbIds, "d", p);
        return NativeQueryRepository.optional("profile.documents", () -> db.iemr(tpl("""
                SELECT id, order_type, asset_type, document_type, content_type, created_date,
                       NULLIF(TRIM(s3_path), '') IS NOT NULL inS3
                     FROM ${DOC}
                     WHERE beneficiary_id IN (${ph}) AND document_type IN (${types})
                       AND (deleted = 0 OR deleted IS NULL)
                     ORDER BY id DESC
                     LIMIT 20""", "ph", ph, "types", XRAY_IMAGE_TYPES, "DOC", tbSrc("tb_diagnostic_document")), p), List.of());
    }

    /** Newest device / AI result per result type (XRAY_CHEST, MTB, MDR_RIF) from tb_diagnostic_result. */
    private Map<String, Map<String, Object>> loadResults(List<Object> stopTbIds) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (stopTbIds == null || stopTbIds.isEmpty()) return out;
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(stopTbIds, "r", p);
        List<Map<String, Object>> rows = NativeQueryRepository.optional("profile.results", () -> db.iemr(tpl("""
                SELECT result_type, provider_status, result_summary, tb_presence, tb_confidence,
                       drug_resistance_presence, created_date
                     FROM ${RES}
                     WHERE beneficiary_id IN (${ph}) AND result_type IS NOT NULL
                       AND (deleted = 0 OR deleted IS NULL)
                     ORDER BY id DESC
                     LIMIT 40""", "ph", ph, "RES", tbSrc("tb_diagnostic_result")), p), List.of());
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            out.putIfAbsent(String.valueOf(r.get("result_type")).toUpperCase(Locale.ROOT), r);
        }
        return out;
    }

    /**
     * Newest response of each given dynamic form (FLW-API t_form_response) with its answers in form order.
     * Each saved section (t_section_response) is its own block, so a repeated section such as one TPT
     * "Follow-up Visit" per visit stays separate. Multi-select answers are joined with ", ".
     * Each form: form, title, status, date, responses, sections [{title, answers (pairs)}].
     */
    private List<Map<String, Object>> loadForms(List<Object> stopTbIds, List<String> formUuids) {
        if (stopTbIds == null || stopTbIds.isEmpty()) return List.of();
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(stopTbIds, "f", p);
        String fh = inList(formUuids, "u", p);
        List<Map<String, Object>> rows = db.readsReporting()
                ? db.iemr("SELECT responseId, formUuid, status, `at`, responses, sectionResponseId, sectionId, sectionName,\n"
                        + "       questionId, questionText, answer\n"
                        + "FROM " + reporting.table("tbmja_fact_form_answer") + "\n"
                        + "WHERE beneficiaryId IN (" + ph + ") AND formUuid IN (" + fh + ")\n"
                        + "ORDER BY responseId DESC, section_order, sectionResponseId, question_order, questionResponseId\n"
                        + "LIMIT 600", p)
                : NativeQueryRepository.optional("profile.forms", () -> db.iemr(tpl("""
                SELECT fr.responseId, f.formUuid, fr.status, COALESCE(fr.submittedAt, fr.createdAt) at,
                       (SELECT COUNT(*) FROM ${I}.t_form_response r2
                             WHERE r2.formId = fr.formId AND r2.beneficiaryId = fr.beneficiaryId) responses,
                       sr.sectionResponseId, sq.sectionId, fs.sectionName, sq.questionId, sq.questionText,
                       COALESCE(NULLIF(TRIM(qo.optionLabel), ''), qr.answerText) answer
                     FROM ${I}.t_form_response fr
                     JOIN ${I}.t_dynamic_form f ON f.formId = fr.formId
                     JOIN ${I}.t_section_response sr ON sr.responseId = fr.responseId
                     JOIN ${I}.t_question_response qr ON qr.sectionResponseId = sr.sectionResponseId
                     JOIN ${I}.t_section_question sq ON sq.questionId = qr.questionId
                     LEFT JOIN ${I}.t_form_section fs ON fs.sectionId = sq.sectionId
                     LEFT JOIN ${I}.t_question_option qo ON qo.optionId = qr.optionId
                     WHERE fr.beneficiaryId IN (${ph}) AND f.formUuid IN (${fh})
                       AND fr.responseId = (SELECT MAX(r3.responseId) FROM ${I}.t_form_response r3
                                                WHERE r3.formId = fr.formId AND r3.beneficiaryId = fr.beneficiaryId)
                     ORDER BY fr.responseId DESC, fs.displayOrder, sr.sectionResponseId, sq.displayOrder, qr.questionResponseId
                     LIMIT 600""", "ph", ph, "fh", fh), p), List.of());
        record Block(Object sectionId, String name, Map<Object, String> questions, Map<Object, List<String>> answers) { }
        Map<Object, Map<String, Object>> forms = new LinkedHashMap<>();
        Map<Object, Map<Object, Block>> blocks = new LinkedHashMap<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            Object rid = r.get("responseId");
            forms.computeIfAbsent(rid, k -> {
                String uuid = jsStr(r.get("formUuid"));
                return params("form", uuid, "title", FORM_TITLES.getOrDefault(uuid, prettyLabel(uuid)),
                        "status", prettyLabel(r.get("status")), "date", fdOr(r.get("at"), NA),
                        "responses", Num.l(r.get("responses")));
            });
            Block b = blocks.computeIfAbsent(rid, k -> new LinkedHashMap<>()).computeIfAbsent(r.get("sectionResponseId"),
                    k -> new Block(r.get("sectionId"), jsTrim(jsStr(or(r.get("sectionName"), ""))), new LinkedHashMap<>(), new LinkedHashMap<>()));
            Object qid = r.get("questionId");
            b.questions().putIfAbsent(qid, jsStr(or(r.get("questionText"), "")));
            String a = jsTrim(jsStr(or(r.get("answer"), "")));
            List<String> list = b.answers().computeIfAbsent(qid, k -> new ArrayList<>());
            if (!a.isEmpty() && !list.contains(a)) list.add(a);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        forms.forEach((rid, form) -> {
            Map<Object, Block> mine = blocks.getOrDefault(rid, Map.of());
            Map<Object, Integer> total = new HashMap<>();
            for (Block b : mine.values()) total.merge(b.sectionId(), 1, Integer::sum);
            Map<Object, Integer> seen = new HashMap<>();
            List<Map<String, Object>> sections = new ArrayList<>();
            for (Block b : mine.values()) {
                int n = seen.merge(b.sectionId(), 1, Integer::sum);
                String title = total.get(b.sectionId()) > 1 ? b.name() + " " + n : b.name();
                List<List<Object>> facts = new ArrayList<>();
                b.questions().forEach((qid, q) -> {
                    List<String> a = b.answers().get(qid);
                    if (!q.isEmpty()) facts.add(pair(q, a == null || a.isEmpty() ? "Not recorded" : String.join(", ", a)));
                });
                sections.add(params("title", title, "answers", facts));
            }
            form.put("sections", sections);
            out.add(form);
        });
        return out;
    }

    /** Label for a diagnostic document row, e.g. "Chest X-ray image (DICOM)". */
    private static String documentLabel(Map<String, Object> d) {
        String type = jsStr(or(d.get("document_type"), "")).toUpperCase(Locale.ROOT);
        String asset = jsStr(or(d.get("asset_type"), "")).toUpperCase(Locale.ROOT);
        String base = switch (type) {
            case "XRAY_CHEST" -> asset.equals("HEATMAP") ? "Chest X-ray heatmap" : "Chest X-ray image";
            case "XRAY_CHEST_ANNOTATED" -> "Chest X-ray annotated heatmap";
            case "CAD" -> "Chest X-ray CAD report";
            case "MTB_REPORT" -> "Truenat MTB report";
            case "MTB_PLUS_REPORT" -> "Truenat MTB Plus report";
            case "MDR_RIF_REPORT" -> "Truenat MTB-RIF report";
            default -> prettyLabel(type);
        };
        String ct = jsStr(or(d.get("content_type"), "")).toLowerCase(Locale.ROOT);
        String kind = ct.contains("dicom") ? "DICOM" : ct.contains("pdf") ? "PDF" : ct.startsWith("image/") ? "image" : ct;
        return kind.isEmpty() ? base : base + " (" + kind + ")";
    }

    /**
     * An X-ray image of this beneficiary, for the viewer: its S3 key ({@code s3_path}) and content type.
     * Null when the document is not this beneficiary's X-ray image (or does not exist).
     */
    /**
     * The S3 key (s3_path) of each X-ray image of the person that is in S3, by document id: the same person and
     * document rule as {@link #documentForBeneficiary}, so the profile can carry a signed link per image. The keys
     * stay on the server; they are never sent in a response.
     */
    public Map<Long, String> documentKeys(Object benRegId, java.util.Collection<?> documentIds) {
        double idd = toNumU(benRegId);
        if (idd == 0 || Double.isNaN(idd)) return Map.of();
        // the documents the profile already selected, by id: no second newest-20 window that can drift from it
        List<Object> docIds = new ArrayList<>();
        for (Object d : documentIds == null ? List.of() : documentIds) {
            long n = Num.l(d);
            if (n > 0) docIds.add(n);
        }
        if (docIds.isEmpty()) return Map.of();
        // the ids the profile lists documents for: its resolved person (also when asked by the details reg id)
        List<Object> ids = withStopTbIds(profileIds(idOut(benRegId)));
        if (ids.isEmpty()) return Map.of();
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(ids, "k", p);
        String dh = inList(docIds, "dk", p);
        List<Map<String, Object>> rows = NativeQueryRepository.optional("profile.documentKeys", () -> db.iemr(tpl("""
                SELECT id, s3_path
                     FROM ${DOC}
                     WHERE id IN (${dh}) AND beneficiary_id IN (${ph}) AND document_type IN (${types})
                       AND (deleted = 0 OR deleted IS NULL) AND NULLIF(TRIM(s3_path), '') IS NOT NULL""",
                "dh", dh, "ph", ph, "types", XRAY_IMAGE_TYPES, "DOC", tbSrc("tb_diagnostic_document")), p), List.of());
        Map<Long, String> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            Object key = r.get("s3_path");
            if (r.get("id") != null && key != null && !String.valueOf(key).isBlank()) {
                out.put(Num.l(r.get("id")), String.valueOf(key).trim());
            }
        }
        return out;
    }

    /**
     * The person ids {@link #beneficiaryProfile} resolves for {@code id}: the id, the person's BenRegId and account
     * id, and the details row's registration id, found as the profile finds the person (its mapping row, else the
     * one whose details row is {@code id}'s), from db_reporting when it is ready, else live. Just {@code id} when
     * the person is not found or the lookup fails.
     */
    List<Object> profileIds(Object id) {
        Map<String, Object> pid = params("id", id);
        try {
            List<Object> fast = reporting.attempt("profile.ids", () -> {
                String person = "SELECT m.ben_reg_id BenRegId, m.ben_account_id BenAccountID, m.details_reg_id BeneficiaryRegID\n"
                        + "FROM " + reporting.table("tbmja_fact_ben_map") + " m\nWHERE m.details_id IS NOT NULL AND ";
                Map<String, Object> row = first(db.iemr(person + "m.ben_reg_id = :id ORDER BY m.id LIMIT 1", pid));
                if (row == null) row = first(db.iemr(person + "m.details_reg_id = :id ORDER BY m.id LIMIT 1", pid));
                return idsOf(id, row);
            });
            if (fast != null) return fast;
            String card = tpl("""
                    SELECT m.BenRegId, m.BenAccountID, d.BeneficiaryRegID
                           FROM ${D}.i_beneficiarymapping m
                           INNER JOIN ${D}.i_beneficiarydetails d
                             ON ${DET_M} AND d.Deleted = 0
                           WHERE m.Deleted = 0""");
            Map<String, Object> row = cs(first(db.identity(card + " AND m.BenRegId = :id LIMIT 1", pid)));
            if (row == null) {
                row = cs(first(db.identity(card + tpl("""
                         AND m.BenDetailsId IN (SELECT kd.BeneficiaryDetailsId FROM ${D}.i_beneficiarydetails kd
                                                WHERE kd.BeneficiaryRegID = :id)
                         AND d.BeneficiaryRegID = :id
                       LIMIT 1"""), pid)));
            }
            return idsOf(id, row);
        } catch (RuntimeException err) {
            com.iemr.tbmja.support.Log.warn("profile.ids_failed", com.iemr.tbmja.support.Log.err(err));
            return List.of(id);
        }
    }

    private static List<Object> idsOf(Object id, Map<String, Object> row) {
        if (row == null) return List.of(id);
        return positiveUnique(Arrays.asList(id, row.get("BenRegId"), row.get("BenAccountID"), row.get("BeneficiaryRegID")));
    }

    public Map<String, Object> documentForBeneficiary(Object benRegId, long documentId) {
        double idd = toNumU(benRegId);
        if (idd == 0 || Double.isNaN(idd) || documentId <= 0) return null;
        List<Object> ids = withStopTbIds(List.of(idOut(benRegId)));
        if (ids.isEmpty()) return null;
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(ids, "b", p);
        p.put("doc", documentId);
        return cs(first(NativeQueryRepository.optional("profile.document", () -> db.iemr(tpl("""
                SELECT id, beneficiary_id, document_type, content_type, s3_path
                     FROM ${DOC}
                     WHERE id = :doc AND beneficiary_id IN (${ph}) AND document_type IN (${types})
                       AND (deleted = 0 OR deleted IS NULL)
                     LIMIT 1""", "ph", ph, "types", XRAY_IMAGE_TYPES, "DOC", tbSrc("tb_diagnostic_document")), p), List.of())));
    }

    /**
     * Truenat devices mapped to a village (BRD DB-26): db_iemr.m_nikshay_device_village_mapping.village_id is
     * the Ni-kshay village id, device_detail_id points to m_nikshay_device_configuration. Only name and
     * serial are read (that table also holds a device password, which is never selected).
     */
    private List<Map<String, Object>> loadTruenatDevices(Object villageId) {
        Long village = Num.posId(villageId == null ? null : String.valueOf(villageId));
        if (village == null) return List.of();
        return NativeQueryRepository.optional("profile.truenatDevices", () -> db.iemr(tpl("""
                SELECT DISTINCT d.device_name, d.device_serial_number
                       FROM ${I}.m_nikshay_device_village_mapping m
                       JOIN ${I}.m_nikshay_device_configuration d ON d.id = m.device_detail_id
                       WHERE m.village_id = :village AND m.is_active = 1 AND d.is_active = 1
                       ORDER BY d.device_name
                       LIMIT 10"""), Map.of("village", village)), List.of());
    }

    /** "name (serial)" list of Truenat devices, or null when none. */
    private static String deviceNames(List<Map<String, Object>> devices) {
        if (devices == null || devices.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        for (Map<String, Object> d : devices) {
            String name = jsTrim(jsStr(or(d.get("device_name"), "")));
            String serial = jsTrim(jsStr(or(d.get("device_serial_number"), "")));
            out.add(name.isEmpty() ? serial : serial.isEmpty() ? name : name + " (" + serial + ")");
        }
        return String.join(", ", out);
    }

    public Map<String, Object> beneficiaryProfile(Object benRegId) {
        double idd = toNumU(benRegId);
        if (idd == 0 || Double.isNaN(idd)) return null;
        Object id = idOut(benRegId);
        java.util.Optional<Map<String, Object>> fast = reporting.attempt("beneficiaryProfile",
                () -> java.util.Optional.ofNullable(beneficiaryProfileReporting(id)));
        if (fast != null) return fast.orElse(null);
        try {
            Map<String, Object> pid = params("id", id);
            // The person's mapping row (m.BenRegId = :id), else the mapping whose details row is :id's. The join
            // picks the details row by BenRegId or by BenDetailsId (IdentityKeys.details), so these two indexed
            // branches find every row "m.BenRegId = :id OR d.BeneficiaryRegID = :id" finds, without reading
            // every mapping (an unknown id took 14 s on 1 M people).
            String card = tpl("""
                    SELECT d.*, m.BenRegId, m.BenAccountID, m.CreatedDate RegDate,
                           (SELECT r.reproductiveStatusId FROM ${D}.i_beneficiarydetails_rmnch r
                                 WHERE r.BeneficiaryRegID = m.BenRegId AND r.reproductiveStatusId IN (1, 2)
                                 ORDER BY r.beneficiaryDetails_RmnchId DESC LIMIT 1) rmnchReproductiveStatusId
                           FROM ${D}.i_beneficiarymapping m
                           INNER JOIN ${D}.i_beneficiarydetails d
                             ON ${DET_M} AND d.Deleted = 0
                           WHERE m.Deleted = 0""");
            Map<String, Object> details = cs(first(db.identity(card + " AND m.BenRegId = :id LIMIT 1", pid)));
            if (details == null) {
                details = cs(first(db.identity(card + tpl("""
                         AND m.BenDetailsId IN (SELECT kd.BeneficiaryDetailsId FROM ${D}.i_beneficiarydetails kd
                                                WHERE kd.BeneficiaryRegID = :id)
                         AND d.BeneficiaryRegID = :id
                       LIMIT 1"""), pid)));
            }
            if (details == null) return null;
            Object detailsRegId = details.get("BeneficiaryRegID");
            details.put("BeneficiaryRegID", or(details.get("BenRegId"), details.get("BeneficiaryRegID")));
            List<Object> benIds = positiveUnique(Arrays.asList(id, details.get("BenRegId"), details.get("BenAccountID"), detailsRegId));
            Map<String, Object> benIn = new LinkedHashMap<>();
            String benPh = inList(benIds, "p", benIn);
            Map<String, Object> address = cs(first(NativeQueryRepository.optional("profile.address", () -> db.identity(tpl("""
                    SELECT a.* FROM ${D}.i_beneficiaryaddress a
                           JOIN ${D}.i_beneficiarymapping m
                             ON ${ADDR_A_M} AND a.Deleted = 0
                           WHERE m.Deleted = 0 AND m.BenRegId = :id LIMIT 1"""), pid), List.of())));
            List<Map<String, Object>> contacts = NativeQueryRepository.optional("profile.contacts", () -> db.identity(tpl("""
                    SELECT c.* FROM ${D}.i_beneficiarycontacts c
                           JOIN ${D}.i_beneficiarymapping m ON m.BenContactsId = c.BenContactsID
                           WHERE m.BenRegId = :id LIMIT 1"""), pid), List.of());
            Map<String, Object> screening = cs(first(NativeQueryRepository.optional("profile.screening", () -> db.iemr(
                    tpl("SELECT * FROM ${I}.tb_screening WHERE ben_reg_id = :id AND deleted = 0 ORDER BY id DESC LIMIT 1"), pid), List.of())));
            Map<String, Object> diag = cs(first(NativeQueryRepository.optional("profile.diagnostics", () -> db.iemr(
                    tpl("SELECT * FROM ${I}.tb_stoptb_diagnostics WHERE ben_reg_id = :id AND deleted = 0 ORDER BY id DESC LIMIT 1"), pid), List.of())));
            List<Map<String, Object>> susRows = NativeQueryRepository.optional("profile.suspected", () -> db.iemr(tpl("""
                    SELECT * FROM ${I}.tb_suspected
                           WHERE benRegID IN (${ph}) OR ben_id IN (${ph})
                           ORDER BY id DESC
                           LIMIT 20""", "ph", benPh), benIn), List.of());
            Map<String, Object> sus = mergeSuspectedRows(susRows);
            Map<String, Object> conf = cs(first(NativeQueryRepository.optional("profile.confirmed", () -> db.iemr(
                    tpl("SELECT * FROM ${I}.tb_confirmed_cases WHERE benRegID = :id ORDER BY id DESC LIMIT 1"), pid), List.of())));
            List<Map<String, Object>> visits = NativeQueryRepository.optional("profile.visits", () -> db.iemr(tpl("""
                    SELECT BenVisitID, VisitCode, VisitDateTime, PregnancyStatus, CreatedBy, VanID, VanSerialNo, VisitCategory, BeneficiaryRegID
                           FROM ${I}.t_benvisitdetail
                           WHERE BeneficiaryRegID IN (${ph})
                             AND (Deleted = 0 OR Deleted IS NULL)
                           ORDER BY VisitDateTime DESC
                           LIMIT 20""", "ph", benPh), benIn), List.of());
            Map<String, Object> visit = cs(first(visits));
            List<Object> visitIdsRaw = new ArrayList<>();
            List<Object> visitCodesRaw = new ArrayList<>();
            for (Map<String, Object> v : visits) {
                visitIdsRaw.add(v.get("BenVisitID"));
                visitCodesRaw.add(v.get("VisitCode"));
            }
            List<Object> visitIds = positiveUnique(visitIdsRaw);
            List<Object> visitCodes = positiveUnique(visitCodesRaw);
            String examSql = tpl("""
                    SELECT * FROM ${I}.tb_stoptb_general_examination
                             WHERE (beneficiary_reg_id IN (${ph}) OR ben_id IN (${ph}))
                               AND (deleted = 0 OR deleted IS NULL)
                             ORDER BY (pulse_rate IS NOT NULL OR systolic_bp IS NOT NULL OR random_blood_sugar IS NOT NULL) DESC,
                               id DESC
                             LIMIT 1""", "ph", benPh);
            List<Object> phy = Par.all(
                    () -> latestPhyRow("t_phy_vitals", benIds, visitIds, visitCodes),
                    () -> latestPhyRow("t_phy_anthropometry", benIds, visitIds, visitCodes),
                    () -> NativeQueryRepository.optional("profile.exam", () -> cs(first(db.iemr(examSql, benIn))), null));
            Map<String, Object> vitals = asMap(phy.get(0));
            Map<String, Object> anth = asMap(phy.get(1));
            Map<String, Object> exam = asMap(phy.get(2));
            Map<String, Object> abha = cs(first(NativeQueryRepository.optional("profile.abha", () -> db.iemr(tpl(
                    "SELECT HealthIdNumber FROM ${I}.t_healthid WHERE BeneficiaryRegID IN (${ph}) AND Deleted = 0 LIMIT 1",
                    "ph", benPh), benIn), List.of())));
            Map<String, Object> refer = cs(first(NativeQueryRepository.optional("profile.refer", () -> db.iemr(tpl("""
                    SELECT ReferredToInstituteName, ReferralReason, CreatedDate
                           FROM ${I}.t_benreferdetails
                           WHERE BeneficiaryRegID IN (${ph}) AND (Deleted = 0 OR Deleted IS NULL)
                           ORDER BY benReferID DESC LIMIT 1""", "ph", benPh), benIn), List.of())));
            Map<String, Object> household = loadHouseholdContacts(benIds);
            List<Object> aiIds = new ArrayList<>(benIds);
            aiIds.add(get(sus, "ben_id"));
            aiIds.add(get(sus, "benRegID"));
            aiIds.add(get(screening, "ben_reg_id"));
            Map<String, Object> cxrAi = loadCxrAi(aiIds);
            List<Map<String, Object>> truenatDevices = loadTruenatDevices(get(address, "PermVillageId"));
            List<Object> stopTbIds = withStopTbIds(aiIds);
            List<Object> extra = Par.all(
                    () -> loadGeo(benIds),
                    () -> loadDocuments(stopTbIds),
                    () -> loadResults(stopTbIds),
                    () -> loadForms(stopTbIds, CONTACT_FORMS),
                    () -> loadForms(stopTbIds, TPT_FORMS));
            return shapeBeneficiaryCard(new Card(details, address, cs(first(contacts)), screening, diag, sus, conf,
                    vitals, anth, exam, abha, visit, refer, household, cxrAi, truenatDevices,
                    asMap(extra.get(0)), rowsOf(extra.get(1)), resultsOf(extra.get(2)),
                    rowsOf(extra.get(3)), rowsOf(extra.get(4))));
        } catch (RuntimeException err) {
            throw NativeQueryRepository.failed("beneficiaryProfile", err);
        }
    }

    /**
     * {@link #beneficiaryProfile} from db_reporting: the identity block from tbmja_fact_ben_map, each section's
     * newest row from tbmja_fact_ben_profile (one row per id, the newest row of each source table for that id),
     * suspected rows, documents, results and forms from their denormalised tables. Each section picks, among
     * the person's ids, the row the live query's ORDER BY ... LIMIT 1 picks; the card is shaped by the same code.
     */
    private Map<String, Object> beneficiaryProfileReporting(Object id) {
        Map<String, Object> pid = params("id", id);
        String person = "SELECT m.ben_reg_id BenRegId, m.ben_account_id BenAccountID, m.details_reg_id BeneficiaryRegID,\n"
                + "       m.first_name FirstName, m.middle_name MiddleName, m.last_name LastName, m.gender Gender, m.dob DOB,\n"
                + "       m.is_death, m.religion, m.community, m.occupation, m.education, m.literacy_status LiteracyStatus,\n"
                + "       m.marital_status MaritalStatus, m.nikshay_id nikshayId, m.perm_state PermState,\n"
                + "       m.perm_district PermDistrict, m.perm_sub_district PermSubDistrict, m.perm_village PermVillage,\n"
                + "       m.village_id PermVillageId, m.perm_pin_code PermPinCode, m.preferred_phone PreferredPhoneNum,\n"
                + "       m.created_date RegDate\n"
                + "FROM " + reporting.table("tbmja_fact_ben_map") + " m\nWHERE m.details_id IS NOT NULL AND ";
        // the person's mapping row, else the one whose details row is :id's (as the live card)
        Map<String, Object> row = first(db.iemr(person + "m.ben_reg_id = :id ORDER BY m.id LIMIT 1", pid));
        if (row == null) row = first(db.iemr(person + "m.details_reg_id = :id ORDER BY m.id LIMIT 1", pid));
        if (row == null) return null;
        Object detailsRegId = row.get("BeneficiaryRegID");
        List<Object> benIds = positiveUnique(Arrays.asList(id, row.get("BenRegId"), row.get("BenAccountID"), detailsRegId));
        Map<String, Object> benIn = new LinkedHashMap<>();
        String benPh = inList(benIds, "p", benIn);
        List<Map<String, Object>> prof = db.iemr("SELECT * FROM " + reporting.table("tbmja_fact_ben_profile")
                + " WHERE id_key IN (" + benPh + ")", benIn);

        Map<String, Object> details = new LinkedHashMap<>();
        for (String k : List.of("FirstName", "MiddleName", "LastName", "Gender", "DOB", "is_death", "religion", "community",
                "occupation", "education", "LiteracyStatus", "MaritalStatus", "nikshayId", "BenRegId", "BenAccountID", "RegDate")) {
            details.put(k, row.get(k));
        }
        Map<String, Object> repro = newest(prof, "rmr", row.get("BenRegId"), "rid");
        details.put("rmnchReproductiveStatusId", get(repro, "rmnchReproductiveStatusId"));
        details.put("BeneficiaryRegID", or(row.get("BenRegId"), detailsRegId));
        Map<String, Object> address = new LinkedHashMap<>();
        for (String k : List.of("PermState", "PermDistrict", "PermSubDistrict", "PermVillage", "PermVillageId", "PermPinCode")) {
            address.put(k, row.get(k));
        }
        Map<String, Object> contacts = row.get("PreferredPhoneNum") == null ? null
                : params("PreferredPhoneNum", row.get("PreferredPhoneNum"));

        Map<String, Object> screening = newest(prof, "s", id, "id");
        Map<String, Object> diag = newest(prof, "d", id, "id");
        Map<String, Object> conf = newest(prof, "c", id, "id");
        Map<String, Object> visit = newest(prof, "v", null, "VisitDateTime", "BenVisitID");
        Map<String, Object> exam = newest(prof, "e", null, "present", "id");
        Map<String, Object> refer = newest(prof, "r", null, "benReferID");
        Map<String, Object> abha = newest(prof, "h", null, "HID");
        Map<String, Object> vitals = newest(prof, "pv", null, "ID");
        Map<String, Object> anth = newest(prof, "pa", null, "ID");
        List<Map<String, Object>> susRows = db.iemr("SELECT * FROM " + tbSrc("tb_suspected")
                + " WHERE benRegID IN (" + benPh + ") OR ben_id IN (" + benPh + ") ORDER BY id DESC LIMIT 20", benIn);
        Map<String, Object> sus = mergeSuspectedRows(susRows);

        // household and GPS: the ids' newest rmnch rows, the household's newest i_householddetails rows
        Map<String, Object> hhRow = newest(prof, "rmh", null, "rid");
        Object hid = get(hhRow, "houseoldId");
        String H = reporting.table("tbmja_dim_household");
        Map<String, Object> geo = params("digipin", get(newest(prof, "rmd", null, "rid"), "digipin"));
        Map<String, Object> gps = newest(prof, "rmg", null, "rid");
        geo.put("lat", get(gps, "lat"));
        geo.put("lng", get(gps, "lng"));
        Map<String, Object> hhGeo = hid == null ? null : first(db.iemr("SELECT\n"
                + "  (SELECT h.digipin FROM " + H + " h WHERE h.houseoldId = :hid AND NULLIF(TRIM(h.digipin), '') IS NOT NULL\n"
                + "     ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhDigipin,\n"
                + "  (SELECT h.gpsLatitude FROM " + H + " h WHERE h.houseoldId = :hid AND h.gpsLatitude IS NOT NULL\n"
                + "     AND h.gpsLongitude IS NOT NULL ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhLat,\n"
                + "  (SELECT h.gpsLongitude FROM " + H + " h WHERE h.houseoldId = :hid AND h.gpsLatitude IS NOT NULL\n"
                + "     AND h.gpsLongitude IS NOT NULL ORDER BY h.houseHoldDetailsId DESC LIMIT 1) hhLng", params("hid", hid)));
        geo.put("hhDigipin", get(hhGeo, "hhDigipin"));
        geo.put("hhLat", get(hhGeo, "hhLat"));
        geo.put("hhLng", get(hhGeo, "hhLng"));
        Map<String, Object> household = householdReporting(benIds, benPh, benIn, hid);

        List<Object> aiIds = new ArrayList<>(benIds);
        aiIds.add(get(sus, "ben_id"));
        aiIds.add(get(sus, "benRegID"));
        aiIds.add(get(screening, "ben_reg_id"));
        Map<String, Object> cxrAi = loadCxrAi(aiIds);
        List<Map<String, Object>> truenatDevices = loadTruenatDevices(address.get("PermVillageId"));
        List<Object> stopTbIds = withStopTbIds(aiIds);
        return shapeBeneficiaryCard(new Card(details, address, contacts, screening, diag, sus, conf,
                vitals, anth, exam, abha, visit, refer, household, cxrAi, truenatDevices,
                geo, loadDocuments(stopTbIds), loadResults(stopTbIds),
                loadForms(stopTbIds, CONTACT_FORMS), loadForms(stopTbIds, TPT_FORMS)));
    }

    /**
     * Section {@code prefix} of the profile rows: the row of {@code onlyId} (null: of any id) that comes first
     * by {@code order} (each descending), with the source column names; null when no id has one.
     */
    static Map<String, Object> newest(List<Map<String, Object>> rows, String prefix, Object onlyId, String... order) {
        String pre = prefix + "__";
        Map<String, Object> best = null;
        for (Map<String, Object> r : rows) {
            if (onlyId != null) {
                Object key = idOut(r.get("id_key"));
                if (key == null || !key.equals(idOut(onlyId))) continue;
            }
            if (r.get(pre + order[order.length - 1]) == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            r.forEach((k, v) -> {
                if (k.startsWith(pre)) m.put(k.substring(pre.length()), v);
            });
            if (best == null || compareDesc(m, best, order) < 0) best = m;
        }
        return best;
    }

    /** Negative when {@code a} sorts before {@code b} by {@code order}, each descending, NULLs last. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareDesc(Map<String, Object> a, Map<String, Object> b, String... order) {
        for (String k : order) {
            Object x = a.get(k), y = b.get(k);
            if (x == null && y == null) continue;
            if (x == null) return 1;
            if (y == null) return -1;
            int c = x instanceof Number && y instanceof Number ? Double.compare(((Number) y).doubleValue(), ((Number) x).doubleValue())
                    : x instanceof Comparable && x.getClass() == y.getClass() ? ((Comparable) y).compareTo(x)
                    : String.valueOf(y).compareTo(String.valueOf(x));
            if (c != 0) return c;
        }
        return 0;
    }

    /** {@link #loadHouseholdContacts} from db_reporting (household id from the ids' newest rmnch row). */
    private Map<String, Object> householdReporting(List<Object> benIds, String benPh, Map<String, Object> benIn, Object hid) {
        Map<String, Object> empty = params("id", "", "head", "", "members", 0L, "people", new ArrayList<>());
        if (positiveUnique(benIds).isEmpty() || !truthy(hid)) return empty;
        Map<String, Object> meta = first(db.iemr("SELECT familyHeadName, familyName, totalHhMembers, houseoldId FROM "
                + reporting.table("tbmja_dim_household") + " WHERE houseoldId = :hid ORDER BY houseHoldDetailsId DESC LIMIT 1",
                params("hid", hid)));
        Map<String, Object> mp = new LinkedHashMap<>(benIn);
        mp.put("hid", hid);
        List<Map<String, Object>> members = db.iemr("SELECT id, houseoldId, rel, rmAge, FirstName, LastName, Gender, DOB FROM "
                + reporting.table("tbmja_fact_household_member") + "\nWHERE houseoldId = :hid AND id NOT IN (" + benPh + ")\n"
                + "ORDER BY rid LIMIT 40", mp);
        String tb = reporting.table("tbmja_fact_ben_tb");
        return shapeHousehold(hid, meta, members, in -> {
            List<Map<String, Object>> rows = db.iemr("SELECT ben_reg_id, s_id, v_id, p_id, p_cxr, p_sputum, p_is_tb_confirmed,\n"
                    + "       p_is_confirmed, c_id FROM " + tb + " WHERE ben_reg_id IN (" + in.sql() + ")", in.params());
            List<Map<String, Object>> screened = new ArrayList<>(), sus = new ArrayList<>(), conf = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Object ben = r.get("ben_reg_id");
                if (r.get("s_id") != null || r.get("v_id") != null) screened.add(row("ben_reg_id", ben));
                if (r.get("p_id") != null) sus.add(row("benRegID", ben, "chest_xray_result", r.get("p_cxr"),
                        "sputum_test_result", r.get("p_sputum"), "is_tb_confirmed", r.get("p_is_tb_confirmed"),
                        "is_confirmed", r.get("p_is_confirmed")));
                if (r.get("c_id") != null) conf.add(row("benRegID", ben));
            }
            return List.of(screened, sus, conf);
        });
    }

    /** [...new Set(list.map(Number).filter(n => n > 0))] */
    private static List<Object> positiveUnique(List<?> raw) {
        Set<Object> out = new LinkedHashSet<>();
        for (Object v : raw) {
            double n = toNumU(v);
            if (n > 0) out.add(idOut(v));
        }
        return new ArrayList<>(out);
    }

    /**
     * A person id as an exact Long when it is a whole number (a Long, an int, a BigInteger / BigDecimal or a
     * digit string): ids such as 105100000000031582 are past 2^53, where a double rounds them
     * (to 105100000000031584), so a lookup by the rounded value finds nobody. Anything else as numOut(Number(v)).
     */
    /**
     * A person id as text for the response: ids such as 105100000000031582 are past 2^53, so as a JSON number
     * JavaScript rounds their last digits. Null stays null.
     */
    static String idText(Object v) {
        if (v == null) return null;
        Object id = idOut(v);
        return id == null ? null : String.valueOf(id);
    }

    static Object idOut(Object v) {
        if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
            return ((Number) v).longValue();
        }
        if (v instanceof BigInteger b && b.bitLength() < 64) return b.longValue();
        if (v instanceof java.math.BigDecimal d) {
            try {
                return d.longValueExact();
            } catch (ArithmeticException e) {
                return numOut(d.doubleValue());
            }
        }
        if (v instanceof CharSequence || v instanceof byte[]) {
            String s = (v instanceof byte[] b ? new String(b, StandardCharsets.UTF_8) : v.toString()).trim();
            if (s.matches("\\+?\\d{1,18}")) return Long.parseLong(s.startsWith("+") ? s.substring(1) : s);
        }
        return numOut(toNumU(v));
    }

    private Map<String, Object> loadHouseholdContacts(List<Object> benIds) {
        Map<String, Object> empty = params("id", "", "head", "", "members", 0L, "people", new ArrayList<>());
        List<Object> ids = positiveUnique(benIds == null ? List.of() : benIds);
        if (ids.isEmpty()) return empty;
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(ids, "h", p);
        Map<String, Object> own = first(NativeQueryRepository.optional("profile.householdId", () -> db.identity(tpl("""
                SELECT houseoldId FROM ${D}.i_beneficiarydetails_rmnch
                     WHERE BeneficiaryRegID IN (${ph})
                       AND houseoldId IS NOT NULL
                       AND (Deleted = 0 OR Deleted IS NULL)
                     ORDER BY beneficiaryDetails_RmnchId DESC
                     LIMIT 1""", "ph", ph), p), List.of()));
        Object hid = get(own, "houseoldId");
        if (!truthy(hid)) return empty;
        Map<String, Object> meta = first(NativeQueryRepository.optional("profile.householdMeta", () -> db.identity(tpl("""
                SELECT familyHeadName, familyName, totalHhMembers, houseoldId
                     FROM ${D}.i_householddetails
                     WHERE houseoldId = :hid
                     ORDER BY houseHoldDetailsId DESC
                     LIMIT 1"""), params("hid", hid)), List.of()));
        Map<String, Object> mp = new LinkedHashMap<>(p);
        mp.put("hid", hid);
        List<Map<String, Object>> members = NativeQueryRepository.optional("profile.householdMembers", () -> db.identity(tpl("""
                SELECT rm.BeneficiaryRegID id, rm.houseoldId, rm.FamilyHeadRelation rel, rm.age rmAge,
                            COALESCE(d.FirstName, d2.FirstName) FirstName,
                            COALESCE(d.LastName, d2.LastName) LastName,
                            COALESCE(d.Gender, d2.Gender) Gender,
                            COALESCE(d.DOB, d2.DOB) DOB
                     FROM ${D}.i_beneficiarydetails_rmnch rm
                     LEFT JOIN ${D}.i_beneficiarydetails d
                       ON d.BeneficiaryRegID = rm.BeneficiaryRegID AND (d.Deleted = 0 OR d.Deleted IS NULL)
                     LEFT JOIN ${D}.i_beneficiarymapping m
                       ON m.BenRegId = rm.BeneficiaryRegID AND m.Deleted = 0
                     LEFT JOIN ${D}.i_beneficiarydetails d2
                       ON ${DET2_M} AND d2.Deleted = 0
                     WHERE rm.houseoldId = :hid
                       AND rm.BeneficiaryRegID IS NOT NULL
                       AND rm.BeneficiaryRegID NOT IN (${ph})
                       AND (rm.Deleted = 0 OR rm.Deleted IS NULL)
                     ORDER BY rm.beneficiaryDetails_RmnchId
                     LIMIT 40""", "ph", ph), mp), List.of());
        String I = db.iemrDb();
        return shapeHousehold(hid, meta, members, memPh -> Par.all(
                () -> NativeQueryRepository.optional("profile.householdScreened", () -> db.iemr(
                        "SELECT ben_reg_id FROM " + I + ".tb_screening WHERE deleted = 0 AND ben_reg_id IN (" + memPh.sql() + ")\n"
                                + "       UNION\n"
                                + "       SELECT BeneficiaryRegID FROM " + I + ".t_benvisitdetail\n"
                                + "        WHERE (Deleted = 0 OR Deleted IS NULL)\n"
                                + "          AND BeneficiaryRegID IN (" + memPh.sql() + ")\n"
                                + "          AND LOWER(IFNULL(VisitCategory,'')) LIKE '%stop%tb%'", memPh.params()), List.of()),
                () -> NativeQueryRepository.optional("profile.householdSuspected", () -> db.iemr(
                        "SELECT benRegID, chest_xray_result, sputum_test_result, is_tb_confirmed, is_confirmed\n"
                                + "       FROM " + I + ".tb_suspected\n"
                                + "       WHERE benRegID IN (" + memPh.sql() + ")\n"
                                + "       ORDER BY id DESC", memPh.params()), List.of()),
                () -> NativeQueryRepository.optional("profile.householdConfirmed", () -> db.iemr(
                        "SELECT benRegID FROM " + I + ".tb_confirmed_cases\n"
                                + "       WHERE benRegID IN (" + memPh.sql() + ")", memPh.params()), List.of())));
    }

    /** An IN list's placeholders and their values. */
    private record InList(String sql, Map<String, Object> params) { }

    /**
     * The household block from its id, its newest i_householddetails row and its members (rmnch rows with
     * names); {@code tb} reads the members' screened / suspected / confirmed rows: screened ids
     * (ben_reg_id), suspected rows newest first (benRegID ...), confirmed ids (benRegID).
     */
    private Map<String, Object> shapeHousehold(Object hid, Map<String, Object> meta, List<Map<String, Object>> rows,
                                               java.util.function.Function<InList, List<Object>> tb) {
        Set<Object> seen = new HashSet<>();
        List<Map<String, Object>> people = new ArrayList<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            double pidN = toNumU(r.get("id"));
            Object pid = idOut(r.get("id"));
            if (pidN == 0 || Double.isNaN(pidN) || seen.contains(pid)) continue;
            seen.add(pid);
            people.add(cs(r));
        }
        String head = joinTruthy(" ", get(meta, "familyHeadName"), get(meta, "familyName"));
        if (people.isEmpty()) {
            return params(
                    "id", jsStr(hid),
                    "head", head,
                    "members", numOut(toNum(or(get(meta, "totalHhMembers"), 0L))),
                    "people", new ArrayList<>());
        }
        Map<String, Object> memParams = new LinkedHashMap<>();
        List<Object> memIds = new ArrayList<>();
        for (Map<String, Object> pr : people) memIds.add(idOut(pr.get("id")));
        String memPh = inList(memIds, "m", memParams);
        List<Object> all = tb.apply(new InList(memPh, memParams));
        Set<Object> screened = new HashSet<>();
        for (Map<String, Object> r : rowsOf(all.get(0))) {
            double k = toNumU(r.get("ben_reg_id"));
            if (k != 0 && !Double.isNaN(k)) screened.add(idOut(r.get("ben_reg_id")));
        }
        Map<Object, Map<String, Object>> susBy = new HashMap<>();
        for (Map<String, Object> r : rowsOf(all.get(1))) {
            double k = toNumU(r.get("benRegID"));
            Object key = idOut(r.get("benRegID"));
            if (k == 0 || Double.isNaN(k) || susBy.containsKey(key)) continue;
            susBy.put(key, cs(r));
        }
        Set<Object> confBy = new HashSet<>();
        for (Map<String, Object> r : rowsOf(all.get(2))) {
            double k = toNumU(r.get("benRegID"));
            if (k != 0 && !Double.isNaN(k)) confBy.add(idOut(r.get("benRegID")));
        }
        List<Map<String, Object>> outPeople = new ArrayList<>();
        for (Map<String, Object> r : people) {
            Object pid = idOut(r.get("id"));
            Map<String, Object> sus = susBy.get(pid);
            boolean hit = screened.contains(pid);
            boolean diagnosed = isTbDiagnosed(sus, confBy.contains(pid));
            Object result = or(pick(sus, "sputum_test_result"), pick(sus, "chest_xray_result"));
            double ageN = numOrNaN(r.get("rmAge"));
            Double age;
            if (Double.isFinite(ageN)) age = ageN;
            else {
                Integer a = ageFromDob(r.get("DOB"));
                age = a == null ? null : a.doubleValue();
            }
            Object sex = sexLabel(r.get("Gender"));
            String ageTxt = joinTruthy(" · ", age != null && Double.isFinite(age) ? numStr(age) + " yrs" : null, sex);
            outPeople.add(params(
                    "id", idText(pid),
                    "name", textOr(Fmt.maskName(joinTruthy(" ", r.get("FirstName"), r.get("LastName"))), "—"),
                    "rel", textOr(r.get("rel"), "—"),
                    "age", ageTxt.isEmpty() ? "Not recorded" : ageTxt,
                    "screened", hit ? "Yes" : "No",
                    "res", textOr(result, hit ? "Screened only" : "NA"),
                    "tpt", hit ? (diagnosed ? "No" : "Yes") : "NA"));
        }
        return params(
                "id", jsStr(hid),
                "head", head,
                "members", numOut(toNum(or(get(meta, "totalHhMembers"), (long) people.size() + 1))),
                "people", outPeople);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> resultsOf(Object o) {
        return o instanceof Map<?, ?> ? (Map<String, Map<String, Object>>) o : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rowsOf(Object o) {
        return o instanceof List<?> ? (List<Map<String, Object>>) o : List.of();
    }

    private Map<String, Object> loadCxrAi(List<Object> benIds) {
        Set<Object> idSet = new LinkedHashSet<>();
        for (Object id : benIds == null ? List.of() : benIds) {
            if (id == null || "".equals(id)) continue;
            idSet.add(normId(id));
        }
        List<Object> ids = new ArrayList<>(idSet);
        if (ids.isEmpty()) return null;
        Map<String, Object> p = new LinkedHashMap<>();
        String ph = inList(ids, "a", p);
        List<Map<String, Object>> extra = NativeQueryRepository.optional("profile.cxrAiIds", () -> db.iemr(tpl("""
                SELECT DISTINCT ben_id FROM ${SUS}
                     WHERE (benRegID IN (${ph}) OR ben_id IN (${ph})) AND ben_id IS NOT NULL""", "ph", ph, "SUS", tbSrc("tb_suspected")), p), List.of());
        Set<Object> allSet = new LinkedHashSet<>(ids);
        for (Map<String, Object> r : extra == null ? List.<Map<String, Object>>of() : extra) {
            Object b = r.get("ben_id");
            if (b != null) allSet.add(normId(b));
        }
        List<Object> all = new ArrayList<>(allSet);
        if (all.isEmpty()) return null;
        Map<String, Object> p2 = new LinkedHashMap<>();
        String ph2 = inList(all, "c", p2);
        // chest X-ray results only: a Truenat (MTB / MDR_RIF) result must never fill the AI (CAD) block
        List<Map<String, Object>> rows = NativeQueryRepository.optional("profile.cxrAi", () -> db.iemr(tpl("""
                SELECT r.raw_response_json, r.result_summary, r.provider_status, r.tb_confidence, r.created_date
                     FROM ${RES} r
                     WHERE r.beneficiary_id IN (${ph2})
                       AND UPPER(r.result_type) = 'XRAY_CHEST'
                       AND (r.deleted = 0 OR r.deleted IS NULL)
                     ORDER BY r.id DESC
                     LIMIT 20""", "ph2", ph2, "RES", tbSrc("tb_diagnostic_result")), p2), List.of());
        if (rows == null || rows.isEmpty()) return null;
        record Ranked(Map<String, Object> row, Map<String, Object> parsed, int score) { }
        List<Ranked> ranked = new ArrayList<>();
        for (Map<String, Object> row : rows) ranked.add(new Ranked(row, parseCxrAiJson(row.get("raw_response_json")), cxrAiScore(row)));
        ranked.sort((a, b) -> Integer.compare(b.score(), a.score()));
        Ranked best = null;
        for (Ranked r : ranked) {
            if (r.score() > 0) {
                best = r;
                break;
            }
        }
        if (best == null) best = ranked.get(0);
        Map<String, Object> parsed = best.parsed();
        List<Object> findings = asList(parsed.get("findings"));
        boolean pending = (findings == null || findings.isEmpty())
                && PENDING.matcher(jsStr(parsed.get("status")) + " " + jsStr(parsed.get("message"))).find();
        return params(
                "summary", or(parsed.get("summary"), best.row().get("result_summary"), ""),
                "status", or(parsed.get("status"), best.row().get("provider_status"), ""),
                "provider", or(parsed.get("provider"), ""),
                "reportedAt", or(parsed.get("reportedAt"), best.row().get("created_date"), null),
                "findings", parsed.get("findings"),
                "imageUrl", or(parsed.get("imageUrl"), ""),
                "pending", pending,
                "message", or(parsed.get("message"), ""));
    }

    /** Numbers compare by value in a JS Set; normalise integral numbers to Long. */
    private static Object normId(Object v) {
        if (v instanceof Number) return idOut(v);
        return v;
    }

    private static int cxrAiScore(Map<String, Object> row) {
        String raw = jsStr(or(row.get("raw_response_json"), ""));
        String st = jsStr(or(row.get("provider_status"), "")).toUpperCase(Locale.ROOT);
        String up = raw.toUpperCase(Locale.ROOT);
        int n = 0;
        if (up.contains("XRAY_CHEST")) n += 6;
        if (up.contains("FINDINGS")) n += 8;
        if (st.equals("COMPLETED")) n += 4;
        if ((up.contains("MTB") || up.contains("MDR_RIF")) && !up.contains("XRAY_CHEST")) n -= 12;
        return n;
    }

    private static Map<String, Object> parseCxrAiJson(Object raw) {
        Map<String, Object> empty = params("findings", new ArrayList<>(), "summary", "", "status", "", "provider", "",
                "reportedAt", null, "message", "", "imageUrl", "");
        Object obj = raw;
        if (obj == null || "".equals(obj)) return empty;
        if (obj instanceof String s) {
            try {
                obj = JSON.readValue(s, Object.class);
            } catch (Exception e) {
                return empty;
            }
        }
        if (obj instanceof byte[] b) {
            try {
                obj = JSON.readValue(new String(b, StandardCharsets.UTF_8), Object.class);
            } catch (Exception e) {
                return empty;
            }
        }
        if (!(obj instanceof Map<?, ?>) && !(obj instanceof List<?>)) return empty;
        Object data = or(prop(obj, "Data"), prop(obj, "data"), obj);
        Object result = or(prop(data, "result"), prop(data, "Result"), new LinkedHashMap<>());
        Object inner = or(prop(result, "rawJson"), prop(result, "raw_json"), new LinkedHashMap<>());
        Object results = or(prop(inner, "results"), prop(inner, "Results"),
                prop(inner, "findings") instanceof List<?> ? inner : new LinkedHashMap<>());
        Object findingsSrc = or(prop(results, "findings"), prop(inner, "findings"), prop(result, "findings"), new ArrayList<>());
        List<Map<String, Object>> findings = new ArrayList<>();
        if (findingsSrc instanceof List<?> list) {
            for (Object f : list) {
                String name = jsTrim(jsStr(or(prop(f, "name"), prop(f, "Name"), "")));
                Object pres = propU(f, "presence");
                if (pres == null || pres == UNDEF) pres = propU(f, "Presence");
                Object confRaw = propU(f, "confidence");
                if (confRaw == null || confRaw == UNDEF) confRaw = propU(f, "Confidence");
                double confidence = confRaw == UNDEF ? Double.NaN : toNum(confRaw);
                if (name.isEmpty()) continue;
                findings.add(params(
                        "name", name,
                        "presence", pres != UNDEF && truthy(pres),
                        "confidence", numOut(confidence)));
            }
        }
        Object components = prop(data, "components");
        Object cad = or(prop(components, "cad"), prop(components, "CAD"), new LinkedHashMap<>());
        String imageRaw = jsTrim(jsStr(or(prop(results, "image"), prop(inner, "image"), prop(result, "image"), "")));
        return params(
                "findings", findings,
                "summary", jsTrim(jsStr(or(prop(result, "summary"), prop(results, "result"), prop(obj, "result_summary"), ""))),
                "status", jsTrim(jsStr(or(prop(data, "status"), prop(cad, "status"), prop(obj, "provider_status"), ""))),
                "provider", jsTrim(jsStr(or(prop(cad, "provider"), ""))),
                "reportedAt", or(prop(result, "reportedAt"), prop(result, "reported_at"), null),
                "message", jsTrim(jsStr(or(prop(obj, "Message"), prop(obj, "message"), ""))),
                "imageUrl", usableCxrImageUrl(imageRaw));
    }

    private static Object prop(Object o, String k) {
        return o instanceof Map<?, ?> m ? m.get(k) : null;
    }

    private static Object propU(Object o, String k) {
        if (o instanceof Map<?, ?> m && m.containsKey(k)) return m.get(k);
        return UNDEF;
    }

    private static String usableCxrImageUrl(Object url) {
        String s = jsTrim(jsStr(or(url, "")));
        if (HTTP.matcher(s).find() || DATA_IMG.matcher(s).find()) return s;
        return "";
    }

    private static Object pick(Map<String, Object> obj, String... keys) {
        if (obj == null) return null;
        for (String k : keys) {
            Object v = obj.get(k);
            if (!blank(v)) return v;
        }
        return null;
    }

    private static boolean filled(Object v) {
        return !blank(v);
    }

    private static Map<String, Object> mergeSuspectedRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return null;
        Map<String, Object> out = new LinkedHashMap<>(rows.get(0));
        for (int i = 1; i < rows.size(); i++) {
            for (Map.Entry<String, Object> e : rows.get(i).entrySet()) {
                if (!filled(out.get(e.getKey())) && filled(e.getValue())) out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    @SafeVarargs
    private static Object pickAll(String[] keys, Map<String, Object>... objs) {
        for (Map<String, Object> obj : objs) {
            Object v = pick(obj, keys);
            if (v != null && !"".equals(v)) return v;
        }
        return null;
    }

    private static String qty(Object v, String unit) {
        if (v == null || "".equals(v)) return null;
        double n = toNum(v);
        String s;
        if (Double.isFinite(n)) {
            double x = n == Math.rint(n) ? n : Double.parseDouble(toFixed1(n));
            s = numStr(x);
        } else {
            s = jsStr(v);
        }
        return unit != null && !unit.isEmpty() ? s + " " + unit : s;
    }

    private static String qty(Object v) {
        return qty(v, null);
    }

    /** Number.prototype.toFixed(1): exact binary value, ties toward +Infinity. */
    private static String toFixed1(double x) {
        BigDecimal bd = new BigDecimal(x).setScale(1, x < 0 ? RoundingMode.HALF_DOWN : RoundingMode.HALF_UP);
        String s = bd.toPlainString();
        return s.equals("-0.0") ? "0.0" : s;
    }

    private static String calcBmi(Object heightCm, Object weightKg) {
        double h = toNum(heightCm);
        double w = toNum(weightKg);
        if (h == 0 || Double.isNaN(h) || w == 0 || Double.isNaN(w)) return null;
        double m = h / 100;
        double bmi = w / (m * m);
        if (!Double.isFinite(bmi)) return numStr(bmi);
        return toFixed1(bmi);
    }

    private static String bpText(Map<String, Object> vitals, Map<String, Object> exam) {
        Object sys = pickAll(new String[] {"AverageSystolicBP", "SystolicBP_1stReading", "SystolicBP", "systolic_bp"}, vitals, exam);
        Object dia = pickAll(new String[] {"AverageDiastolicBP", "DiastolicBP_1stReading", "DiastolicBP", "diastolic_bp"}, vitals, exam);
        if (sys == null && dia == null) return null;
        if (sys != null && dia != null) return qty(sys) + "/" + qty(dia) + " mmHg";
        return qty(sys != null ? sys : dia) + " mmHg";
    }

    private static Boolean flag(Object v) {
        if (v == null || "".equals(v)) return null;
        if (v instanceof byte[] b) return b.length > 0 ? b[b.length - 1] != 0 : null;
        if (v instanceof Boolean b) return b;
        // mysql2 returns DECIMAL as a string, so BigDecimal takes the string path below.
        if (v instanceof Number n && !(v instanceof BigDecimal)) return n.doubleValue() != 0;
        String raw = jsStr(v);
        if (raw.equals("\u0000")) return false;
        if (raw.equals("\u0001")) return true;
        String s = jsTrim(lower(raw));
        if (List.of("1", "true", "yes", "y", "checked", "positive").contains(s)) return true;
        if (List.of("0", "false", "no", "n", "unchecked", "negative").contains(s)) return false;
        return null;
    }

    private static String yn(Object v, String empty) {
        Boolean f = flag(v);
        if (Boolean.TRUE.equals(f)) return "Yes";
        if (Boolean.FALSE.equals(f)) return "No";
        return empty;
    }

    private static Object recorded(Object v) {
        return recorded(v, NA);
    }

    private static Object recorded(Object v, String empty) {
        if (blank(v)) return empty;
        if (v instanceof byte[]) return yn(v, NA);
        if (v instanceof Boolean) return yn(v, NA);
        String s = jsStr(v);
        if (CTRL.matcher(s).find()) return yn(v, NA);
        return v;
    }

    private static String prettyLabel(Object v) {
        String s = jsTrim(jsStr(or(v, "")).replaceAll("[\"\\[\\]]", ""));
        if (s.isEmpty()) return "";
        if (LGBTQ.matcher(s).find()) return "LGBTQAI+";
        String t = lower(s.replaceAll("_+", " "));
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            boolean word = isAsciiWord(c);
            boolean prevWord = i > 0 && isAsciiWord(t.charAt(i - 1));
            sb.append(word && !prevWord ? Character.toUpperCase(c) : c);
        }
        return sb.toString();
    }

    private static boolean isAsciiWord(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    private static List<String> parseFactorList(Object v) {
        List<String> out = new ArrayList<>();
        if (v == null || "".equals(v)) return out;
        String raw = jsTrim(jsStr(v));
        try {
            Object parsed = JSON.readValue(raw, Object.class);
            if (parsed instanceof List<?> list) {
                for (Object x : list) {
                    String l = prettyLabel(x);
                    if (!l.isEmpty()) out.add(l);
                }
                return out;
            }
        } catch (Exception e) {
            // comma / semicolon list
        }
        for (String x : raw.split("[,;]", -1)) {
            String l = prettyLabel(x);
            if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    private static Integer ageFromDob(Object dob) {
        return ageFromDob(dob, null);
    }

    /** Whole years from the birth date to {@code at} (the registration date; today when it is missing). */
    static Integer ageFromDob(Object dob, Object at) {
        if (!truthy(dob)) return null;
        ZonedDateTime d = Fmt.toDate(dob);
        if (d == null) return null;
        ZonedDateTime on = truthy(at) ? Fmt.toDate(at) : null;
        ZonedDateTime t = on != null ? on : ZonedDateTime.now(Fmt.IST);
        int a = t.getYear() - d.getYear();
        int m = t.getMonthValue() - d.getMonthValue();
        if (m < 0 || (m == 0 && t.getDayOfMonth() < d.getDayOfMonth())) a -= 1;
        return a < 0 ? 0 : a;
    }

    private static Object sexLabel(Object g) {
        String s = lower(jsStr(or(g, "")));
        if (s.startsWith("m")) return "Male";
        if (s.startsWith("f")) return "Female";
        if (s.startsWith("t")) return "Transgender";
        return truthy(g) ? g : null;
    }

    private static boolean isPresumptive(Map<String, Object> s) {
        if (s == null) return false;
        String v = lower(jsStr(or(s.get("sympotomatic"), s.get("symptomatic"), "")));
        return !v.isEmpty() && !List.of("no", "n", "0").contains(v);
    }

    private static boolean isTbDiagnosed(Map<String, Object> sus, boolean conf) {
        if (conf) return true;
        if (truthy(flag(get(sus, "is_tb_confirmed"))) || truthy(flag(get(sus, "is_confirmed")))) return true;
        String tn = lower(jsStr(or(get(sus, "sputum_test_result"), "")));
        if (tn.contains("positive")) return true;
        return tn.contains("detect") && !tn.contains("not detect");
    }

    // TB case statuses of BRD DB-25 (also the DB-24 list column).
    static final String ST_MICRO = "TB confirmed (Microbiologically)";
    static final String ST_CLINICAL = "Clinically diagnosed";
    static final String ST_SUGGESTIVE = "Abnormal – suggestive of TB";
    static final String ST_NOT_SUGGESTIVE = "Abnormal – not suggestive of TB";
    static final String ST_NORMAL = "Normal";

    /** Chest X-ray result classes; values as stored by STOP-TB (app enum ChestXrayResult) plus older free text. */
    enum CxrClass { SUGGESTIVE, NOT_SUGGESTIVE, NORMAL, INVALID }

    /**
     * Classifies a stored X-ray result. STOP-TB stores "TB Presumptive", "Abnormal but not TB Presumptive",
     * "Normal" and "AI Invalid Result" ("Positive" / "Negative" on older rows). Order matters: the
     * "not ... presumptive" and "abnormal" checks run before "presumptive" and "normal". Null when blank
     * or not recognised.
     */
    static CxrClass cxrClass(Object value) {
        String l = lower(jsTrim(jsStr(or(value, ""))));
        if (l.isEmpty()) return null;
        if (l.contains("invalid")) return CxrClass.INVALID;
        if (l.contains("not tb presumptive") || l.contains("non-tb") || l.contains("not suggest")
                || l.startsWith("abnormal")) return CxrClass.NOT_SUGGESTIVE;
        if (l.contains("presumptive") || l.equals("positive") || l.contains("suggest")) return CxrClass.SUGGESTIVE;
        if (l.contains("normal") || l.equals("negative")) return CxrClass.NORMAL;
        return null;
    }

    /**
     * Sputum / Truenat (MTB) result: TRUE for "TB Positive" / "MTB detected", FALSE for "TB Negative" /
     * "MTB not detected", null for blank, "Invalid/Error" or anything else.
     */
    static Boolean mtbPositive(Object value) {
        String l = lower(jsTrim(jsStr(or(value, ""))));
        if (l.isEmpty() || l.contains("invalid") || l.contains("error")) return null;
        if (l.contains("not detect") || l.contains("negative")) return Boolean.FALSE;
        if (l.contains("positive") || l.contains("detect")) return Boolean.TRUE;
        return null;
    }

    /**
     * Current TB case status (BRD DB-24 / DB-25), first match wins:
     * <ol>
     *   <li>TB confirmed (Microbiologically): tb_suspected.is_tb_confirmed / is_confirmed (STOP-TB sets them
     *       when the sputum result is "TB Positive"), or a positive sputum / Truenat result.</li>
     *   <li>Clinically diagnosed: on the TB register (tb_confirmed_cases) without microbiological evidence.
     *       STOP-TB has no separate clinical-diagnosis field.</li>
     *   <li>Abnormal – suggestive / Abnormal – not suggestive / Normal: from the chest X-ray result.</li>
     *   <li>Otherwise Presumptive TB (symptomatic screening), No TB (screened), or Not screened.</li>
     * </ol>
     */
    static String caseStatus(Map<String, Object> conf, Map<String, Object> sus, Map<String, Object> diag, Map<String, Object> screening) {
        boolean flagged = truthy(flag(get(sus, "is_tb_confirmed"))) || truthy(flag(get(sus, "is_confirmed")));
        if (flagged || Boolean.TRUE.equals(mtbPositive(or(get(diag, "truenat_result"), get(sus, "sputum_test_result"))))) {
            return ST_MICRO;
        }
        if (conf != null) return ST_CLINICAL;
        CxrClass cxr = cxrClass(or(get(diag, "digital_chest_xray_result"), get(sus, "chest_xray_result")));
        if (cxr == CxrClass.SUGGESTIVE) return ST_SUGGESTIVE;
        if (cxr == CxrClass.NOT_SUGGESTIVE) return ST_NOT_SUGGESTIVE;
        if (cxr == CxrClass.NORMAL) return ST_NORMAL;
        if (isPresumptive(screening)) return "Presumptive TB";
        if (screening != null || diag != null) return "No TB";
        return "Not screened";
    }

    private static Object maskAbha(Object v) {
        String s = jsStr(or(v, ""));
        if (s.length() < 8) return or(v, null);
        return s.substring(0, 3) + "XXXX-XXXX-" + s.substring(s.length() - 4);
    }

    private static Object maskNikshay(Object v) {
        String s = jsStr(or(v, ""));
        if (s.length() < 4) return or(v, null);
        return "NK-XXXX" + s.substring(s.length() - 4);
    }

    private static List<Object> pair(String k, Object v) {
        List<Object> p = new ArrayList<>(2);
        p.add(k);
        p.add(v);
        return p;
    }

    @SafeVarargs
    private static List<List<Object>> pairs(List<Object>... ps) {
        return new ArrayList<>(Arrays.asList(ps));
    }

    private static Object blankToNull(Object v) {
        return blank(v) ? null : v;
    }

    /** "lat, lng" with 6 decimals; null when either is missing or both are 0. */
    private static String latLng(Object lat, Object lng) {
        if (blank(lat) || blank(lng)) return null;
        double a = toNum(lat);
        double b = toNum(lng);
        if (Double.isNaN(a) || Double.isNaN(b) || (a == 0 && b == 0)) return null;
        return String.format(Locale.ROOT, "%.6f, %.6f", a, b);
    }

    /**
     * Device / AI result facts from one tb_diagnostic_result row: X-ray (CAD) gives TB presence and
     * confidence; Truenat MTB gives MTB detected; MDR_RIF gives rifampicin resistance. Empty when no row.
     */
    private static List<List<Object>> deviceFacts(Map<String, Object> r, boolean xray) {
        List<List<Object>> out = new ArrayList<>();
        if (r == null) return out;
        String type = jsStr(or(r.get("result_type"), "")).toUpperCase(Locale.ROOT);
        String name = xray ? "AI (CAD)" : type.equals("MDR_RIF") ? "Truenat MTB-RIF" : "Truenat MTB";
        out.add(pair(name + " status", recorded(prettyLabel(r.get("provider_status")), "Not recorded")));
        out.add(pair(name + " result", recorded(r.get("result_summary"), "Not recorded")));
        if (xray) {
            out.add(pair("AI TB presence", yn(r.get("tb_presence"), "Not recorded")));
            Object c = r.get("tb_confidence");
            out.add(pair("AI TB confidence", blank(c) ? "Not recorded" : String.format(Locale.ROOT, "%.2f", toNum(c))));
        } else if (type.equals("MDR_RIF")) {
            out.add(pair("Rifampicin resistance", yn(r.get("drug_resistance_presence"), "Not recorded")));
        } else {
            out.add(pair("MTB detected", yn(r.get("tb_presence"), "Not recorded")));
        }
        out.add(pair(name + " reported", fdOr(r.get("created_date"), "Not recorded")));
        return out;
    }

    private static String fdOr(Object v, String empty) {
        return truthy(v) ? Fmt.fd(v) : empty;
    }

    private Map<String, Object> shapeBeneficiaryCard(Card p) {
        Map<String, Object> d = p.details();
        Object id = d.get("BeneficiaryRegID");
        String fullName = joinTruthy(" ", d.get("FirstName"), d.get("MiddleName"), d.get("LastName"));
        String name = Fmt.maskName(fullName);
        Integer age = ageFromDob(d.get("DOB"), d.get("RegDate"));
        Object sex = sexLabel(d.get("Gender"));
        String status = caseStatus(p.conf(), p.sus(), p.diag(), p.screening());
        boolean dead = truthy(or(flag(d.get("is_death")), get(p.conf(), "date_of_death")));
        String addr = null;
        if (p.address() != null) {
            Map<String, Object> a = p.address();
            List<String> parts = new ArrayList<>();
            for (Object x : Arrays.asList(or(a.get("PermAddressLine1"), a.get("AddressLine1")), a.get("PermVillage"),
                    a.get("PermSubDistrict"), a.get("PermDistrict"), a.get("PermState"))) {
                if (truthy(x) && !jsTrim(jsStr(x)).isEmpty()) parts.add(jsStr(x));
            }
            addr = String.join(", ", parts);
        }
        Object phone = pick(p.contacts(), "PhoneNo", "PhoneNo1", "PreferredPhoneNum", "EmergencyNumber", "AlternateContactNumber");
        Object height = pick(p.anth(), "Height_cm", "height", "Height");
        Object weight = pick(p.anth(), "Weight_Kg", "weight", "Weight");
        Object bmi = or(pick(p.anth(), "BMI", "bmi"), calcBmi(height, weight));
        Object muac = pick(p.anth(), "MidUpperArmCircumference_MUAC_cm", "MUAC", "muac");
        Object temp = pick(p.vitals(), "Temperature", "temperature");
        Map<String, Object> s = p.screening() != null ? p.screening() : new LinkedHashMap<>();
        boolean hasScreen = p.screening() != null;
        Map<String, Object> sus = p.sus() != null ? p.sus() : new LinkedHashMap<>();
        Object cxrRes = pick(sus, "chest_xray_result");
        Object sputumRes = pick(sus, "sputum_test_result");
        boolean cxrDone = Boolean.TRUE.equals(flag(sus.get("is_chest_xray_done"))) || truthy(cxrRes);
        boolean referred = Boolean.TRUE.equals(flag(sus.get("is_referred")));
        boolean sputumDone = Boolean.TRUE.equals(flag(sus.get("is_sputum_collected"))) || truthy(sputumRes);
        boolean tnDone = truthy(sputumRes);
        boolean rifDone = truthy(pick(sus, "mdr_rif_result"));
        Object village = pick(p.address(), "PermVillage");
        Object nikshay = or(pick(sus, "nikshay_id"), pick(p.diag(), "nikshay_id"), pick(d, "nikshayId"));
        Object hiv = pick(s, "hiv_status");
        List<String> riskFactors = parseFactorList(s.get("key_population_risk_factors"));
        Map<String, Object> ai = p.cxrAi();
        Map<String, Object> hh = p.household();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", idText(id));
        out.put("name", name);
        out.put("sub", joinTruthy(" · ", id, village));
        out.put("status", status);
        out.put("alive", dead ? "Deceased" : "Alive");
        String ageSex = joinTruthy(" · ", age == null ? null : (age == 0 ? "<1" : String.valueOf(age)) + " yrs", sex);
        out.put("identity", pairs(
                pair("Beneficiary ID", jsStr(id)),
                pair("Name", name),
                pair("Age / sex", ageSex.isEmpty() ? NA : ageSex),
                pair("Date of birth", fdOr(d.get("DOB"), NA)),
                pair("Pregnancy", recorded(or(pick(p.visit(), "PregnancyStatus"), registrationPregnancy(d)))),
                pair("Religion", recorded(pick(d, "religion", "Religion"))),
                pair("Caste category", recorded(pick(d, "community", "communityName"))),
                pair("Occupation", recorded(pick(d, "occupation", "Occupation"))),
                pair("Education", recorded(pick(d, "education", "LiteracyStatus"))),
                pair("Marital status", recorded(pick(d, "MaritalStatus"))),
                pair("ABHA number", truthy(get(p.abha(), "HealthIdNumber")) ? maskAbha(get(p.abha(), "HealthIdNumber")) : "Not created"),
                pair("Ni-kshay ID", truthy(nikshay) ? maskNikshay(nikshay) : "Not applicable"),
                pair("Mobile", truthy(phone) ? Fmt.maskMob(phone) : NA),
                pair("Address", truthy(addr) ? addr : NA),
                pair("PIN code", recorded(pick(p.address(), "PermPinCode", "PinCode"))),
                pair("DIGIPIN", recorded(or(blankToNull(get(p.geo(), "digipin")), blankToNull(get(p.geo(), "hhDigipin"))))),
                pair("GPS location", recorded(or(latLng(get(p.geo(), "lat"), get(p.geo(), "lng")),
                        latLng(get(p.geo(), "hhLat"), get(p.geo(), "hhLng")))))));
        out.put("vitals", pairs(
                pair("Height", recorded(qty(height, "cm"))),
                pair("Weight", recorded(qty(weight, "kg"))),
                pair("BMI", recorded(qty(bmi))),
                pair("MUAC", recorded(qty(muac, "cm"))),
                pair("Temperature", recorded(qty(temp, temp != null && toNum(temp) > 45 ? "°F" : "°C"))),
                pair("Pulse", recorded(qty(pickAll(new String[] {"PulseRate", "pulse", "pulse_rate"}, p.vitals(), p.exam()), "bpm"))),
                pair("Blood pressure", recorded(bpText(p.vitals(), p.exam()))),
                pair("SpO₂", recorded(qty(pick(p.vitals(), "spo2", "SpO2", "SPO2"), "%"))),
                pair("Respiratory rate", recorded(qty(pick(p.vitals(), "RespiratoryRate", "respiratoryRate"), "/min")))));
        out.put("symptoms", pairs(
                pair("Visit date", hasScreen && truthy(s.get("visit_date")) ? Fmt.fd(s.get("visit_date")) : NA),
                pair("Coughing more than 2 weeks", sym(hasScreen, s, "cough_check")),
                pair("Blood in sputum", sym(hasScreen, s, "blood_check")),
                pair("Fever > 2 weeks", sym(hasScreen, s, "fever_check")),
                pair("Rise of fever in evening", sym(hasScreen, s, "rise_of_fever")),
                pair("Loss of appetite", sym(hasScreen, s, "loss_of_appetite")),
                pair("Loss of weight", sym(hasScreen, s, "weight_check")),
                pair("Night sweats", sym(hasScreen, s, "sweats_check")),
                pair("Chest pain", sym(hasScreen, s, "chest_pain")),
                pair("Shortness of breath", sym(hasScreen, s, "shortness_of_breath")),
                pair("Fatigue", sym(hasScreen, s, "fatigue")),
                pair("Failure to gain weight (in children)", sym(hasScreen, s, "failure_to_gain_weight")),
                pair("Decreased activity or playfulness (in children)", sym(hasScreen, s, "decreased_activity_or_playfulness")),
                pair("Others", sym(hasScreen, s, "others")),
                pair("History of TB", sym(hasScreen, s, "history_check")),
                pair("Are you currently taking anti-TB drugs", sym(hasScreen, s, "drugs_check")),
                pair("Anyone in family currently suffering from TB", sym(hasScreen, s, "family_check")),
                pair("Beneficiary is asymptomatic", hasScreen ? recorded(s.get("asymptomatic"), "Not recorded") : NA),
                pair("Presumptive TB", hasScreen ? recorded(s.get("sympotomatic"), isPresumptive(s) ? "Yes" : "No") : NA),
                pair("HIV status", hasScreen ? recorded(truthy(hiv) ? prettyLabel(hiv) : null, "Not recorded") : NA)));
        out.put("risks", !riskFactors.isEmpty()
                ? pairs(pair("Key population risk factors", String.join(", ", riskFactors)))
                : pairs(pair("Key population risk factors", hasScreen ? "Not recorded" : NA)));

        Map<String, Object> cxr = new LinkedHashMap<>();
        String aiPendingLabel = truthy(get(ai, "pending")) ? "Pending" : null;
        cxr.put("facts", p.sus() != null
                ? pairs(
                pair("Chest X-ray result", cxrDone ? recorded(cxrRes, "Not recorded") : "NA"),
                pair("Chest X-ray done", yn(sus.get("is_chest_xray_done"), cxrDone ? "Yes" : "Not recorded")),
                pair("Visit date", fdOr(sus.get("visit_date"), "Not recorded")),
                pair("Visit", recorded(sus.get("visit_label"), "Not recorded")),
                pair("AI summary", recorded(get(ai, "summary"), aiPendingLabel != null ? aiPendingLabel : "Not recorded")),
                pair("AI provider", recorded(get(ai, "provider"), "Not recorded")),
                pair("Reason for refusal of X-ray", cxrDone ? "NA" : recorded(sus.get("reason_for_refusal_xray"), "Not recorded")),
                pair("Referred", cxrDone ? "NA" : yn(sus.get("is_referred"), "Not recorded")),
                pair("Referral facility", cxrDone || !referred ? "NA" : recorded(sus.get("referral_facility"), "Not recorded")),
                pair("Reason for suspicion", recorded(sus.get("reason_for_suspicion"), "Not recorded")),
                pair("Type of TB case", recorded(sus.get("type_of_tb_case"), "Not recorded")))
                : pairs(
                pair("Chest X-ray result", NA),
                pair("AI summary", recorded(get(ai, "summary"), aiPendingLabel != null ? aiPendingLabel : NA))));
        cxr.put("device", deviceFacts(p.results().get("XRAY_CHEST"), true));
        cxr.put("imageAvailable", truthy(get(ai, "imageUrl")));
        cxr.put("imageUrl", or(get(ai, "imageUrl"), ""));
        cxr.put("ai", ai);
        out.put("cxr", cxr);
        List<Map<String, Object>> docs = new ArrayList<>();
        for (Map<String, Object> doc : p.documents()) {
            docs.add(params("id", doc.get("id"), "label", documentLabel(doc), "orderType", doc.get("order_type"),
                    "contentType", doc.get("content_type"), "date", fdOr(doc.get("created_date"), NA),
                    "inS3", truthy(flag(doc.get("inS3")))));
        }
        out.put("documents", docs);

        Map<String, Object> sputum = new LinkedHashMap<>();
        sputum.put("facts", p.sus() != null
                ? pairs(
                pair("Sputum test result", sputumDone ? recorded(sputumRes, "Not recorded") : "NA"),
                pair("Sputum collected", yn(sus.get("is_sputum_collected"), sputumDone ? "Yes" : "Not recorded")),
                pair("Sputum submitted at", sputumDone ? recorded(sus.get("sputum_submitted"), "Not recorded") : "NA"),
                pair("Visit date", fdOr(sus.get("visit_date"), "Not recorded")),
                pair("Reason for refusal of sputum", sputumDone ? "NA" : recorded(sus.get("reason_for_refusal_sputum"), "Not recorded")),
                pair("Reason for refusal of Truenat", tnDone ? "NA" : recorded(sus.get("reason_for_refusal_mtb"), "Not recorded")),
                pair("MDR / RIF result", rifDone || tnDone ? recorded(sus.get("mdr_rif_result"), "Not recorded") : "NA"),
                pair("Reason for refusal of MDR-RIF", rifDone ? "NA" : recorded(sus.get("reason_for_refusal_mdrrif"), "Not recorded")),
                pair("TB confirmed", yn(sus.get("is_tb_confirmed"), "Not recorded")),
                pair("DRTB confirmed", yn(sus.get("is_drtb_confirmed"), "Not recorded")),
                pair("Follow-ups", recorded(sus.get("followups"), "Not recorded")),
                pair("Ni-kshay ID", truthy(sus.get("nikshay_id")) ? maskNikshay(sus.get("nikshay_id")) : "Not recorded"))
                : pairs(pair("Sputum test result", NA)));
        List<List<Object>> tnDevice = new ArrayList<>(deviceFacts(p.results().get("MTB"), false));
        tnDevice.addAll(deviceFacts(p.results().get("MDR_RIF"), false));
        sputum.put("device", tnDevice);
        out.put("sputum", sputum);

        Object cultureReferred = or(flag(get(p.diag(), "recommended_for_liquid_culture")), flag(s.get("recommended_for_liquid_culture")));
        Map<String, Object> culture = new LinkedHashMap<>();
        culture.put("referred", cultureReferred);
        culture.put("facts", pairs(
                pair("Liquid culture", truthy(cultureReferred) ? "Referred" : "Not referred"),
                pair("Result", recorded(pick(p.diag(), "liquid_culture_result"),
                        truthy(flag(get(p.diag(), "recommended_for_liquid_culture"))) ? NA : "Not applicable"))));
        out.put("culture", culture);

        out.put("clinical", p.refer() != null
                ? pairs(
                pair("Referred to", recorded(pick(p.refer(), "ReferredToInstituteName"))),
                pair("Date", fdOr(p.refer().get("CreatedDate"), NA)),
                pair("Referral reason", recorded(pick(p.refer(), "ReferralReason"))))
                : pairs(pair("Clinical referral", "Not referred")));
        out.put("wgs", null);
        out.put("other", pairs(
                pair("Haemoglobin", recorded(qty(pick(p.vitals(), "Hemoglobin", "haemoglobin"), "g/dL"))),
                pair("Random blood sugar", recorded(qty(pickAll(new String[] {"BloodGlucose_Random", "rbs", "RBS", "random_blood_sugar"},
                        p.vitals(), p.exam()), "mg/dL")))));
        Object tsd = get(p.conf(), "treatment_start_date");
        out.put("treatment", pairs(
                pair("TB treatment", truthy(tsd) ? "Initiated " + Fmt.fd(tsd) : p.conf() != null ? "On file" : "Not applicable"),
                pair("Regimen", recorded(pick(p.conf(), "regimen_type"), p.conf() != null ? NA : "Not applicable")),
                pair("Ni-kshay notification", truthy(nikshay) ? "Notified" : "—"),
                pair("Recommended for TPT", yn(sus.get("is_recommended_for_tpt"), "Not recorded"))));
        out.put("tptForms", p.tptForms());
        out.put("contactForms", p.contactForms());
        out.put("householdInfo", pairs(
                pair("Household ID", or(get(hh, "id"), "Not recorded")),
                pair("Family head", or(get(hh, "head"), "Not recorded")),
                pair("Household members", truthy(get(hh, "members")) ? jsStr(get(hh, "members")) : "Not recorded")));
        List<Object> people = asList(get(hh, "people"));
        out.put("household", people == null ? new ArrayList<>() : new ArrayList<>(people.subList(0, Math.min(20, people.size()))));
        Object lastContact = truthy(get(p.visit(), "VisitDateTime")) ? Fmt.fd(get(p.visit(), "VisitDateTime"))
                : truthy(get(p.screening(), "visit_date")) ? Fmt.fd(get(p.screening(), "visit_date")) : NA;
        out.put("vital", dead
                ? pairs(
                pair("Status", "Deceased"),
                pair("Date of death", fdOr(get(p.conf(), "date_of_death"), NA)),
                pair("Place", recorded(pick(p.conf(), "place_of_death"))),
                pair("Cause", recorded(pick(p.conf(), "reason_for_death"))))
                : pairs(
                pair("Status", "Alive"),
                pair("Last contact", lastContact)));
        Object van = or(pick(p.visit(), "VanID"), pick(p.screening(), "vanID"));
        Object capturedBy = or(pick(p.visit(), "CreatedBy"), pick(p.screening(), "created_by"));
        out.put("audit", pairs(
                pair("Captured by", recorded(capturedBy)),
                pair("Captured by role", recorded(userRoles(capturedBy))),
                pair("Captured at", lastContact),
                pair("Synced to central", truthy(pick(p.screening(), "SyncedDate")) ? Fmt.fd(get(p.screening(), "SyncedDate")) : NA),
                pair("Device (van laptop serial)", recorded(or(pick(p.screening(), "vanSerialNo"), pick(p.visit(), "VanSerialNo"),
                        pick(p.sus(), "vanSerialNo"), pick(p.diag(), "vanSerialNo")))),
                pair("Van ID", truthy(van) ? jsStr(van) : NA),
                pair("Truenat device(s) for village", recorded(deviceNames(p.truenatDevices()))),
                pair("Camp", or(village, truthy(van) ? "Van " + jsStr(van) : NA))));
        return asMap(sanitizeBits(out));
    }

    /**
     * The role names (m_role, through m_userservicerolemapping) of the user whose UserName is {@code userName},
     * comma separated; null when there is no such user or role, or the lookup fails (the profile must not fail).
     */
    private Object userRoles(Object userName) {
        if (!truthy(userName)) return null;
        try {
            String I = db.iemrDb();
            Map<String, Object> row = first(db.iemr("SELECT GROUP_CONCAT(DISTINCT r.RoleName ORDER BY r.RoleName SEPARATOR ', ') roles\n"
                    + "FROM " + I + ".m_user u\n"
                    + "JOIN " + I + ".m_userservicerolemapping urm ON urm.UserID = u.UserID AND (urm.Deleted = 0 OR urm.Deleted IS NULL)\n"
                    + "JOIN " + I + ".m_role r ON r.RoleID = urm.RoleID AND (r.Deleted = 0 OR r.Deleted IS NULL)\n"
                    + "WHERE u.UserName = :u AND (u.Deleted = 0 OR u.Deleted IS NULL)", params("u", jsStr(userName))));
            return get(row, "roles");
        } catch (RuntimeException err) {
            com.iemr.tbmja.support.Log.warn("profile.role_failed", com.iemr.tbmja.support.Log.err(err));
            return null;
        }
    }

    private static String sym(boolean hasScreen, Map<String, Object> s, String col) {
        return hasScreen ? yn(s.get(col), "Not recorded") : NA;
    }

    /**
     * sanitizeBits, plus the JSON shapes Node would have produced: dates become ISO strings
     * (Date.toJSON) and DECIMAL values become strings (mysql2 default).
     */
    private static Object sanitizeBits(Object v) {
        if (v == null) return null;
        if (v instanceof byte[]) return yn(v, NA);
        if (v instanceof String s && CTRL.matcher(s).find()) return yn(v, NA);
        if (v instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object x : list) out.add(sanitizeBits(x));
            return out;
        }
        if (isTemporal(v)) return isoJs(v);
        if (v instanceof BigDecimal bd) return bd.toPlainString();
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), sanitizeBits(e.getValue()));
            return out;
        }
        return v;
    }

    // ------------------------------------------------------------------ JS semantics helpers

    private static boolean truthy(Object v) {
        return Num.truthy(v);
    }

    /** JS {@code a || b || c}: first truthy value, else the last one. */
    private static Object or(Object... vs) {
        for (int i = 0; i < vs.length - 1; i++) if (truthy(vs[i])) return vs[i];
        return vs.length == 0 ? null : vs[vs.length - 1];
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    /** utils.js isBlank with JS trim semantics. */
    private static boolean blank(Object v) {
        if (v == null) return true;
        if (v instanceof Double x && !Double.isFinite(x)) return true;
        if (v instanceof Float x && !Float.isFinite(x)) return true;
        if (v instanceof String str) {
            String t = jsTrim(str);
            return t.isEmpty() || t.equals("null") || t.equals("undefined") || t.equals("NaN") || t.equals("—");
        }
        return false;
    }

    private static String textOr(Object v, String empty) {
        if (blank(v)) return empty;
        return jsTrim(jsStr(v));
    }

    /** utils.js numOr(v, NaN). */
    private static double numOrNaN(Object v) {
        boolean zero = v instanceof Number n && !(v instanceof BigDecimal) && n.doubleValue() == 0;
        if (blank(v) && !zero) return Double.NaN;
        double n = toNum(v);
        return Double.isFinite(n) ? n : Double.NaN;
    }

    private static boolean isJsSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '﻿';
    }

    /** String.prototype.trim (does not strip control characters, unlike Java trim). */
    private static String jsTrim(String s) {
        int a = 0;
        int b = s.length();
        while (a < b && isJsSpace(s.charAt(a)) && !isCtrlNonSpace(s.charAt(a))) a++;
        while (b > a && isJsSpace(s.charAt(b - 1)) && !isCtrlNonSpace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    /** Character.isWhitespace treats U+001C..U+001F as whitespace; JS does not. */
    private static boolean isCtrlNonSpace(char c) {
        return c >= '\u001C' && c <= '\u001F';
    }

    private static String joinTruthy(String sep, Object... parts) {
        List<String> out = new ArrayList<>();
        for (Object x : parts) if (truthy(x)) out.add(jsStr(x));
        return String.join(sep, out);
    }

    private static boolean isTemporal(Object v) {
        return v instanceof java.util.Date || v instanceof LocalDateTime || v instanceof LocalDate
                || v instanceof Instant || v instanceof OffsetDateTime || v instanceof ZonedDateTime;
    }

    /** Date.prototype.toJSON for a DB date read in the server zone (IST). */
    private static String isoJs(Object v) {
        ZonedDateTime z = Fmt.toDate(v);
        return z == null ? null : ISO_JS.format(z.toInstant());
    }

    /** JS String(v). */
    private static String jsStr(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) return s;
        if (v instanceof BigDecimal bd) return bd.toPlainString();
        if (v instanceof Double || v instanceof Float) return numStr(((Number) v).doubleValue());
        if (v instanceof byte[] b) return new String(b, StandardCharsets.UTF_8);
        if (isTemporal(v)) {
            ZonedDateTime z = Fmt.toDate(v);
            return z == null ? "Invalid Date" : z.format(JS_DATE_STR);
        }
        if (v instanceof Map<?, ?>) return "[object Object]";
        if (v instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object x : list) out.add(x == null ? "" : jsStr(x));
            return String.join(",", out);
        }
        return String.valueOf(v);
    }

    /** JS Number(v) where null means JS null (0). */
    private static double toNum(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof Boolean b) return b ? 1 : 0;
        if (v instanceof byte[] b) return toNum(new String(b, StandardCharsets.UTF_8));
        if (isTemporal(v)) {
            ZonedDateTime z = Fmt.toDate(v);
            return z == null ? Double.NaN : z.toInstant().toEpochMilli();
        }
        if (v instanceof Map<?, ?>) return Double.NaN;
        if (v instanceof List<?>) return toNum(jsStr(v));
        String s = jsTrim(String.valueOf(v));
        if (s.isEmpty()) return 0;
        if (s.equals("Infinity") || s.equals("+Infinity")) return Double.POSITIVE_INFINITY;
        if (s.equals("-Infinity")) return Double.NEGATIVE_INFINITY;
        if (JS_HEX.matcher(s).matches()) return new BigInteger(s.substring(2), 16).doubleValue();
        if (JS_DEC.matcher(s).matches()) return Double.parseDouble(s);
        return Double.NaN;
    }

    /** JS Number(v) where a Java null stands for a missing value (undefined, so NaN). */
    private static double toNumU(Object v) {
        return v == null ? Double.NaN : toNum(v);
    }

    /** A JS number as JSON would carry it: whole numbers as Long, NaN/Infinity as null. */
    private static Object numOut(double x) {
        if (!Double.isFinite(x)) return null;
        if (x == 0) return 0L;
        return Fmt.jsNumber(x);
    }

    /** Number.prototype.toString(). */
    private static String numStr(double x) {
        if (Double.isNaN(x)) return "NaN";
        if (Double.isInfinite(x)) return x > 0 ? "Infinity" : "-Infinity";
        if (x == 0) return "0";
        double ax = Math.abs(x);
        if (x == Math.rint(x) && ax < 1e21) return new BigDecimal(x).toBigInteger().toString();
        if (ax >= 1e-6 && ax < 1e21) return new BigDecimal(Double.toString(x)).stripTrailingZeros().toPlainString();
        String[] parts = Double.toString(x).split("E");
        String mant = parts[0].contains(".") ? parts[0].replaceAll("0+$", "").replaceAll("\\.$", "") : parts[0];
        int exp = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
        return mant + "e" + (exp >= 0 ? "+" : "") + exp;
    }
}
