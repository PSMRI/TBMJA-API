package com.iemr.tbmja.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.iemr.tbmja.dto.Camp;
import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport.ApiError;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Camps, their status and the date / camp-status part of the dashboard filters - all read from
 * what AMRIT records, no tables of our own.
 *
 * <p>A camp is a camp team (van) working in a village: the rows of
 * {@code db_iemr.i_ben_flow_outreach} with that {@code vanID} and {@code villageID} (Nikshay
 * village id, set by STOP-TB from the village the camp selected). Its days are the visit dates.
 * The village chain (PHI, TU, district, state) comes from the Nikshay masters.</p>
 *
 * <p>When db_reporting is ready the camps are read from {@code tbmja_agg_camp_day}, built by the nightly
 * job at the lowest level (van + village + day), so a request only sums a small table; else from the
 * visits as above. Both give the same camps, days and people.</p>
 *
 * <p>Request rules ({@link #applyCampFilters}):</p>
 * <ul>
 *   <li>No {@code from}/{@code to}: the last {@value #DEFAULT_DAYS} days ({@code dates=all}: no limit).</li>
 *   <li>{@code campStatus=CONDUCTED,ONGOING}: only records registered by a camp team on the days of
 *       one of its camps with that status, inside the user's area and the dates.</li>
 * </ul>
 */
@Service
public class CampService {

    public static final int DEFAULT_DAYS = 30;
    /**
     * Up to this many matching camps the queries get one parameter set per camp (fast: MySQL reads the camps' villages
     * by index). Above it, on db_reporting, the queries select the matching camps in SQL instead (Filters.campStatusDay,
     * Reporting.campMatch), whatever their number; on the live tables the caller must narrow the filter.
     */
    static final int MAX_CAMP_WINDOWS = 800;
    private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() { };
    /** Visit date of a flow row: the visit, else registration, else row creation. */
    static final String VISIT_DAY = "COALESCE(bf.visitDate, bf.registrationDate, bf.created_date)";

    private final NativeQueryRepository db;
    private final GeoService geo;
    private final DashCache cache;
    private final SyncService sync;
    private final Supplier<LocalDateTime> now;
    private final Supplier<LocalDate> today;
    private final Reporting reporting;

    public CampService(NativeQueryRepository db, GeoService geo, DashCache cache, SyncService sync) {
        this(db, geo, cache, sync, Reporting.off());
    }

    @Autowired
    public CampService(NativeQueryRepository db, GeoService geo, DashCache cache, SyncService sync, Reporting reporting) {
        this(db, geo, cache, sync, () -> LocalDateTime.now(Fmt.IST), reporting);
    }

    CampService(NativeQueryRepository db, GeoService geo, DashCache cache, SyncService sync, Supplier<LocalDateTime> now) {
        this(db, geo, cache, sync, now, Reporting.off());
    }

    CampService(NativeQueryRepository db, GeoService geo, DashCache cache, SyncService sync, Supplier<LocalDateTime> now,
                Reporting reporting) {
        this.db = db;
        this.geo = geo;
        this.cache = cache;
        this.sync = sync;
        this.now = now;
        this.today = () -> now.get().toLocalDate();
        this.reporting = reporting == null ? Reporting.off() : reporting;
    }

    // ---------------------------------------------------------------- filters

    /** Fills default dates and camp windows on F (after the geography scope is applied). */
    public Filters applyCampFilters(Filters F) {
        if (F.from.isEmpty() && F.to.isEmpty() && !"all".equalsIgnoreCase(F.dates)) {
            LocalDate d = today.get();
            F.from = d.minusDays(DEFAULT_DAYS - 1L).toString();
            F.to = d.toString();
            F.defaultDates = true;
        }
        if (!F.from.isEmpty()) day(F.from);
        if (!F.to.isEmpty()) day(F.to);
        if (!F.from.isEmpty() && !F.to.isEmpty() && F.from.compareTo(F.to) > 0) {
            throw new ApiError(400, "bad-date-range");
        }
        Set<CampStatus> wanted = CampStatus.parseList(F.campStatus);
        if (wanted == null) throw new ApiError(400, "bad-camp-status");
        if (wanted.isEmpty()) {
            F.campStatus = "";
            F.campWindows = null;
            return F;
        }
        F.campStatus = String.join(",", wanted.stream().map(Enum::name).toList());
        F.campStatusDay = "";
        F.campScope = null;
        if (reporting.enabled()) return applyCampStatusReporting(F, wanted);
        List<Filters.CampWindow> windows = new ArrayList<>();
        CampRows rows = campRows(F, true);
        LocalDate statusDay = statusDay(rows.asOf());
        for (Camp c : rows.camps()) {
            if (wanted.contains(CampStatus.derive(c.getEndDate(), statusDay))) {
                windows.add(new Filters.CampWindow(c.getVanId(), c.getVillageId(), c.getStartDate().toString(),
                        c.getEndDate().toString()));
            }
        }
        if (windows.size() > MAX_CAMP_WINDOWS) throw new ApiError(400, "too-many-camps");
        F.campWindows = windows;
        return F;
    }

    /**
     * {@link #applyCampFilters}' camp status on db_reporting. The matching camps are found and counted in SQL
     * ({@link #matchingCampsSql}, at most {@link #MAX_CAMP_WINDOWS} + 1 rows), so no request loads every camp of its
     * area: up to the limit they become windows (one parameter set each); above it the queries match the camps in
     * SQL (Reporting.campMatch) and campWindows is left empty, with campStatusDay and campScope set.
     */
    private Filters applyCampStatusReporting(Filters F, Set<CampStatus> wanted) {
        if (F.denyGeo) {
            F.campWindows = new ArrayList<>();
            return F;
        }
        Filters key = F.copy();
        key.campWindows = null;
        key.campStatus = "";
        LocalDate statusDay = statusDay();
        List<Map<String, Object>> rows = cache.filter("camps:match:" + F.campStatus + ":" + statusDay, key, ROWS,
                () -> reporting.attempt("camps.match", () -> {
                    Map<String, Object> params = GeoService.filterParams(key);
                    return db.iemr(matchingCampsSql(key, wanted, statusDay, params), params);
                }));
        List<Filters.CampWindow> windows = new ArrayList<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            windows.add(new Filters.CampWindow(Num.i(r.get("van")), intOrNull(r.get("village")),
                    String.valueOf(r.get("firstDay")), String.valueOf(r.get("lastDay"))));
        }
        if (windows.size() > MAX_CAMP_WINDOWS) {
            // too many for one parameter set each: the queries match them in SQL from tbmja_agg_camp_day
            Filters scope = F.copy();
            scope.campWindows = null;
            F.campStatusDay = statusDay.toString();
            F.campScope = scope;
            windows = new ArrayList<>();
        }
        F.campWindows = windows;
        return F;
    }

    /**
     * The camps of F's area, user states, team and dates (as {@link #aggCampSql} lists them) whose status is wanted
     * ({@link CampStatus#derive}: ONGOING when the last visit is on or after the status day), as windows, newest first;
     * at most {@link #MAX_CAMP_WINDOWS} + 1 rows: one more than the limit says there are too many.
     */
    String matchingCampsSql(Filters F, Set<CampStatus> wanted, LocalDate statusDay, Map<String, Object> params) {
        String having = "";
        if (wanted.size() == 1) {
            params.put("statusDay", statusDay.toString());
            having = wanted.contains(CampStatus.ONGOING) ? "\nHAVING MAX(c.day) >= :statusDay" : "\nHAVING MAX(c.day) < :statusDay";
        }
        return "SELECT c.van_id van, c.village_id village,\n"
                + "       DATE_FORMAT(MIN(c.day), '%Y-%m-%d') firstDay,\n"
                + "       DATE_FORMAT(MAX(c.day), '%Y-%m-%d') lastDay\n"
                + aggFromWhere(F, params) + "\n"
                + "GROUP BY c.van_id, c.state_id, c.district_id, c.tu_id, c.facility_id, c.village_id" + having + "\n"
                + "ORDER BY lastDay DESC, c.van_id, c.village_id\n"
                + "LIMIT " + (MAX_CAMP_WINDOWS + 1);
    }

    /** The date range and camp status a response covers. */
    public static Map<String, Object> period(Filters F) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", F.from.isEmpty() ? null : F.from);
        m.put("to", F.to.isEmpty() ? null : F.to);
        m.put("defaultRange", F.defaultDates);
        m.put("defaultDays", F.defaultDates ? DEFAULT_DAYS : null);
        m.put("campStatus", F.campStatus.isEmpty() ? List.of() : List.of(F.campStatus.split(",")));
        return m;
    }

    // ---------------------------------------------------------------- camps from visits

    /** A camp and its status today. */
    public record CampView(Camp camp, CampStatus status) { }

    /** Camps in F's area and team with visits in F's dates, with status. */
    public List<CampView> campViews(Filters F) {
        CampRows rows = campRows(F, true);
        // the status day of the data run these camp rows came from, not of whichever run is live now
        LocalDate d = statusDay(rows.asOf());
        List<CampView> out = new ArrayList<>();
        for (Camp c : rows.camps()) out.add(new CampView(c, CampStatus.derive(c.getEndDate(), d)));
        return out;
    }

    /**
     * The day a camp's last visit is compared with ({@link CampStatus#derive}): the last day the data holds. The camps
     * are read from db_reporting, refreshed nightly, so it has no visits of the refresh day: the status day is the day
     * before the last successful refresh (never after today). Without db_reporting (live tables): today.
     */
    LocalDate statusDay() {
        return statusDay(reporting.asOf());
    }

    /** {@link #statusDay()} for the run that finished at {@code asOf} (null: live tables, today). */
    LocalDate statusDay(String asOf) {
        LocalDate d = today.get();
        if (asOf == null || asOf.length() < 10) return d;
        try {
            LocalDate lastFull = LocalDate.parse(asOf.substring(0, 10)).minusDays(1);
            return lastFull.isAfter(d) ? d : lastFull;
        } catch (java.time.format.DateTimeParseException notADay) {
            return d;
        }
    }

    /** Every camp with visits in the period is conducted or ongoing, so all of them are active. */
    public List<Camp> activeCamps(Filters F) {
        return camps(F, true);
    }

    /** Every camp in F's area and team, any date (to find the area's camp teams and last camp). */
    public List<Camp> campsInArea(Filters F) {
        return camps(F, false);
    }

    /** Camp rows with the db_reporting run they were read from (asOf; null when read from the live tables). */
    record CampRows(List<Camp> camps, String asOf) { }

    /** Column added to each cached camp row: the db_reporting run (asOf) the row was read from. */
    static final String DATA_AS_OF = "dataAsOf";

    private List<Camp> camps(Filters F, boolean inPeriod) {
        return campRows(F, inPeriod).camps();
    }

    /**
     * Reads rows from db_reporting and tags each with the run they belong to: asOf is read before and after the
     * query, and the query is run once more when a nightly run was published in between, so the rows and their
     * asOf come from the same run. Cached together, so a status is never worked out from another run's day.
     */
    List<Map<String, Object>> withDataDay(java.util.function.Supplier<List<Map<String, Object>>> read) {
        List<Map<String, Object>> rows = List.of();
        String asOf = null;
        for (int i = 0; i < 2; i++) {
            String before = reporting.asOf();
            rows = read.get();
            asOf = reporting.asOf();
            if (java.util.Objects.equals(before, asOf)) break;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows == null ? List.<Map<String, Object>>of() : rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.put(DATA_AS_OF, asOf);
            out.add(m);
        }
        return out;
    }

    private CampRows campRows(Filters F, boolean inPeriod) {
        if (F.denyGeo) return new CampRows(List.of(), null);
        Filters key = F.copy();
        key.campWindows = null;
        key.campStatus = "";
        if (!inPeriod) {
            key.from = "";
            key.to = "";
        }
        List<Map<String, Object>> rows = cache.filter("camps:" + (inPeriod ? "period" : "all"), key, ROWS, () -> {
            List<Map<String, Object>> fast = reporting.attempt("camps.agg", () -> withDataDay(() -> {
                Map<String, Object> params = GeoService.filterParams(key);
                return db.iemr(aggCampSql(key, params), params);
            }));
            if (fast != null) return fast;
            return NativeQueryRepository.checked("camps.fromVisits", () -> {
                Map<String, Object> params = GeoService.filterParams(key);
                return db.iemr(campSql(key, params), params);
            });
        });
        List<Camp> out = new ArrayList<>();
        if (rows == null) return new CampRows(out, null);
        String asOf = null;
        for (Map<String, Object> r : rows) {
            if (asOf == null && r.get(DATA_AS_OF) != null) asOf = String.valueOf(r.get(DATA_AS_OF));
            out.add(new Camp(Num.i(r.get("van")), intOrNull(r.get("state")), intOrNull(r.get("district")),
                    intOrNull(r.get("tu")), intOrNull(r.get("facility")), intOrNull(r.get("village")),
                    LocalDate.parse(String.valueOf(r.get("firstDay"))), LocalDate.parse(String.valueOf(r.get("lastDay"))),
                    Num.i(r.get("days")), Num.l(r.get("people")), r.get("syncedAt") == null ? null : String.valueOf(r.get("syncedAt"))));
        }
        // rows cached before they carried their run: the live run (db_reporting on); live tables: none
        if (asOf == null && reporting.enabled()) asOf = reporting.asOf();
        return new CampRows(out, asOf);
    }

    /**
     * One row per van + village from i_ben_flow_outreach, joined up the Nikshay village chain
     * (only villages present in the masters count), filtered by area picks / user states, team and dates.
     */
    String campSql(Filters F, Map<String, Object> params) {
        return "SELECT bf.vanID van, d.NikshayStateID state, t.NikshayDistrictID district, f.NikshayTUID tu,\n"
                + "       v.NikshayFacilityID facility, v.NikshayVillageID village,\n"
                + "       DATE_FORMAT(MIN(" + VISIT_DAY + "), '%Y-%m-%d') firstDay,\n"
                + "       DATE_FORMAT(MAX(" + VISIT_DAY + "), '%Y-%m-%d') lastDay,\n"
                + "       COUNT(DISTINCT DATE(" + VISIT_DAY + ")) days,\n"
                + "       COUNT(DISTINCT bf.beneficiary_reg_id) people,\n"
                + "       DATE_FORMAT(MAX(bf.SyncedDate), '%Y-%m-%d %H:%i:%s') syncedAt\n"
                + visitsFromWhere(F, params) + "\n"
                + "GROUP BY bf.vanID, d.NikshayStateID, t.NikshayDistrictID, f.NikshayTUID, v.NikshayFacilityID, v.NikshayVillageID\n"
                + "ORDER BY lastDay DESC, bf.vanID, v.NikshayVillageID";
    }

    /**
     * DB-16 actual camp days for F's area, team and dates: distinct visit days over all vans, so two teams
     * working on the same day count that day once.
     */
    public int distinctCampDays(Filters F) {
        if (F.denyGeo) return 0;
        Filters key = F.copy();
        key.campWindows = null;
        key.campStatus = "";
        List<Map<String, Object>> rows = cache.filter("camps:days", key, ROWS, () -> {
            List<Map<String, Object>> fast = reporting.attempt("camps.agg.days", () -> {
                Map<String, Object> params = GeoService.filterParams(key);
                return db.iemr("SELECT COUNT(DISTINCT c.day) days\n" + aggFromWhere(key, params), params);
            });
            if (fast != null) return fast;
            return NativeQueryRepository.checked("camps.days", () -> {
                Map<String, Object> params = GeoService.filterParams(key);
                return db.iemr("SELECT COUNT(DISTINCT DATE(" + VISIT_DAY + ")) days\n" + visitsFromWhere(key, params), params);
            });
        });
        return rows == null || rows.isEmpty() ? 0 : Num.i(rows.get(0).get("days"));
    }

    /**
     * {@link #campSql} over the pre-computed {@code tbmja_agg_camp_day}: the same columns, summed. People: each
     * person once, on their first visit day in the range (prev_day before {@code from}, or none).
     */
    String aggCampSql(Filters F, Map<String, Object> params) {
        String firstInRange = F.from.isEmpty() ? "c.prev_day IS NULL" : "(c.prev_day IS NULL OR c.prev_day < :from)";
        return "SELECT c.van_id van, c.state_id state, c.district_id district, c.tu_id tu,\n"
                + "       c.facility_id facility, c.village_id village,\n"
                + "       DATE_FORMAT(MIN(c.day), '%Y-%m-%d') firstDay,\n"
                + "       DATE_FORMAT(MAX(c.day), '%Y-%m-%d') lastDay,\n"
                + "       COUNT(DISTINCT c.day) days,\n"
                + "       COALESCE(SUM(CASE WHEN " + firstInRange + " THEN c.people ELSE 0 END), 0) people,\n"
                + "       DATE_FORMAT(MAX(c.synced_at), '%Y-%m-%d %H:%i:%s') syncedAt\n"
                + aggFromWhere(F, params) + "\n"
                + "GROUP BY c.van_id, c.state_id, c.district_id, c.tu_id, c.facility_id, c.village_id\n"
                + "ORDER BY lastDay DESC, c.van_id, c.village_id";
    }

    /**
     * FROM / WHERE over tbmja_agg_camp_day with the conditions of {@link #visitsFromWhere}. Also used by
     * CoverageService for the active counts, so a card's active camps are exactly the camps listed here.
     */
    String aggFromWhere(Filters F, Map<String, Object> params) {
        return aggFromWhere(F, params, reporting.table("tbmja_agg_camp_day"));
    }

    /** {@link #aggFromWhere} on {@code campTable} (db_reporting's tbmja_agg_camp_day), for Reporting.campMatch. */
    public static String aggFromWhere(Filters F, Map<String, Object> params, String campTable) {
        List<String> where = new ArrayList<>();
        where.add("1 = 1");
        if (!F.village.isEmpty()) where.add("c.village_id = :village");
        if (!F.facility.isEmpty()) where.add("c.facility_id = :facility");
        if (!F.tu.isEmpty()) where.add("c.tu_id = :tu");
        if (!F.district.isEmpty()) where.add("c.district_id = :district");
        if (!F.state.isEmpty()) where.add("c.state_id = :state");
        if (F.state.isEmpty() && F.hasScopeStates()) {
            List<String> ph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("cst" + i, F.scopeStates.get(i));
                ph.add(":cst" + i);
            }
            where.add("c.state_id IN (" + String.join(",", ph) + ")");
        }
        return "FROM " + campTable + " c\n"
                + "WHERE " + String.join("\n  AND ", where) + "\n"
                + "  " + GeoService.teamSql("c.van_id", F) + "\n"
                + "  " + GeoService.dateSql("c.day", F);
    }

    /** FROM / WHERE over i_ben_flow_outreach for F's area picks, user states, team and dates. */
    private String visitsFromWhere(Filters F, Map<String, Object> params) {
        String I = db.iemrDb();
        List<String> where = new ArrayList<>();
        where.add("(bf.deleted = 0 OR bf.deleted IS NULL)");
        where.add("bf.vanID IS NOT NULL");
        where.add(GeoService.alive("v") + " AND " + GeoService.alive("f") + " AND " + GeoService.alive("t") + " AND " + GeoService.alive("d"));
        if (!F.village.isEmpty()) where.add("v.NikshayVillageID = :village");
        if (!F.facility.isEmpty()) where.add("v.NikshayFacilityID = :facility");
        if (!F.tu.isEmpty()) where.add("f.NikshayTUID = :tu");
        if (!F.district.isEmpty()) where.add("t.NikshayDistrictID = :district");
        if (!F.state.isEmpty()) where.add("d.NikshayStateID = :state");
        if (F.state.isEmpty() && F.hasScopeStates()) {
            List<String> ph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("cst" + i, F.scopeStates.get(i));
                ph.add(":cst" + i);
            }
            where.add("d.NikshayStateID IN (" + String.join(",", ph) + ")");
        }
        String team = GeoService.teamSql("bf.vanID", F);
        String dates = GeoService.dateSql(VISIT_DAY, F);
        return "FROM " + I + ".i_ben_flow_outreach bf\n"
                + "JOIN " + I + ".m_nikshay_village v ON v.NikshayVillageID = bf.villageID\n"
                + "JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID\n"
                + "JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID\n"
                + "JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID\n"
                + "WHERE " + String.join("\n  AND ", where) + "\n"
                + "  " + team + "\n"
                + "  " + dates;
    }

    private static Integer intOrNull(Object v) {
        Long n = Num.posId(v);
        return n == null ? null : n.intValue();
    }

    // ---------------------------------------------------------------- GET /api/camps

    /** The camps for F with status, counts, and the last sync to central per camp and for the area. */
    public Map<String, Object> campList(Filters F) {
        return campList(F, null, 0);
    }

    /**
     * {@link #campList(Filters)} with the mop-up count: {@code mopUp} gets the camp villages (any status) and the
     * threshold, and answers how many are below it (null = unknown). There are no camp plans, so planned and
     * notConducted are null.
     */
    public Map<String, Object> campList(Filters F, java.util.function.BiFunction<Set<Integer>, Integer, Long> mopUp, int threshold) {
        return campList(F, mopUp, null, threshold);
    }

    /**
     * {@link #campList(Filters, java.util.function.BiFunction, int)} with the mop-up villages as a list too:
     * {@code mopUpList} gets the finished camp villages and the threshold and answers the villages below it (null =
     * unknown); summary.mopUp is then the list's size, so the two always match. Finished camp village: one with a
     * camp in the period and no ongoing camp.
     */
    public Map<String, Object> campList(Filters F, java.util.function.BiFunction<Set<Integer>, Integer, Long> mopUp,
                                        java.util.function.BiFunction<Set<Integer>, Integer, List<Map<String, Object>>> mopUpList,
                                        int threshold) {
        return campList(F, mopUp, mopUpList, threshold, null);
    }

    /**
     * As above, with {@code camps} limited to one page ({@code pager} null: every camp) and a {@code paging} block.
     * The summary, sync and mop-up figures still count every camp; only the page's rows get their area names looked up.
     */
    public Map<String, Object> campList(Filters F, java.util.function.BiFunction<Set<Integer>, Integer, Long> mopUp,
                                        java.util.function.BiFunction<Set<Integer>, Integer, List<Map<String, Object>>> mopUpList,
                                        int threshold, com.iemr.tbmja.support.Pager pager) {
        Set<CampStatus> wanted = CampStatus.parseList(F.campStatus);
        List<CampView> all = campViews(F);
        Map<CampStatus, Long> counts = new EnumMap<>(CampStatus.class);
        for (CampStatus s : CampStatus.values()) counts.put(s, 0L);
        Set<Integer> villages = new LinkedHashSet<>();
        Set<Integer> teams = new LinkedHashSet<>();
        long people = 0;
        SyncInfo syncInfo = syncInfo(all);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CampView v : all) {
            counts.merge(v.status(), 1L, Long::sum);
            villages.add(v.camp().getVillageId());
            teams.add(v.camp().getVanId());
            people += v.camp().getPeople();
            if (wanted != null && !wanted.isEmpty() && !wanted.contains(v.status())) continue;
            Map<String, Object> m = campJson(v);
            m.put("sync", syncInfo.perCamp.get(v.camp().getId()));
            rows.add(m);
        }
        int matching = rows.size();
        if (pager != null) rows = new ArrayList<>(pager.slice(rows));
        rows = geo.lookupGeoNames(rows);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", (long) all.size());
        summary.put("conducted", counts.get(CampStatus.CONDUCTED));
        summary.put("ongoing", counts.get(CampStatus.ONGOING));
        summary.put("notConducted", null);   // needs camp plans (microplanning): AMRIT has none
        summary.put("planned", null);        // same
        // mop-up only for finished camp villages: a village with an ongoing camp is still being screened
        Set<Integer> ongoingVillages = new LinkedHashSet<>();
        for (CampView v : all) if (v.status() == CampStatus.ONGOING) ongoingVillages.add(v.camp().getVillageId());
        Set<Integer> finishedVillages = new LinkedHashSet<>(villages);
        finishedVillages.removeAll(ongoingVillages);
        finishedVillages.remove(null);
        List<Map<String, Object>> mopUpVillages = mopUpList == null ? null : mopUpList.apply(finishedVillages, threshold);
        Long mopUpCount = mopUpVillages != null ? Long.valueOf(mopUpVillages.size())
                : mopUp == null ? null : mopUp.apply(finishedVillages, threshold);
        boolean mopUpKnown = mopUpList != null || mopUp != null;
        summary.put("mopUp", mopUpCount);
        summary.put("mopUpThreshold", mopUpKnown ? threshold : null);
        summary.put("villages", villages.size());
        summary.put("teams", teams.size());
        summary.put("people", people);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("period", period(F));
        body.put("summary", summary);
        body.put("sync", syncInfo.summary);
        body.put("camps", rows);
        if (pager != null) body.put("paging", pager.meta(matching));
        body.put("mopUpVillages", mopUpVillages);
        return body;
    }

    static Map<String, Object> campJson(CampView v) {
        Camp c = v.camp();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("startDate", c.getStartDate().toString());
        m.put("endDate", c.getEndDate().toString());
        m.put("days", c.getDays());
        m.put("people", c.getPeople());
        m.put("status", v.status().name());
        m.put("statusLabel", v.status().label);
        m.put("stateId", c.getStateId());
        m.put("districtId", c.getDistrictId());
        m.put("tuId", c.getTuId());
        m.put("facilityId", c.getFacilityId());
        m.put("villageId", c.getVillageId());
        m.put("teamId", c.getVanId());
        return m;
    }

    /**
     * DB-05 "data as of": the newest successful sync to central among the camp teams that have
     * worked in F's area (any date), worked out like {@link SyncService} (newest SyncedDate /
     * synced_date per van). {@code at} is null when no team has synced yet.
     */
    public Map<String, Object> dataAsOf(Filters F) {
        Set<Integer> vans = new LinkedHashSet<>();
        for (Camp c : campsInArea(F)) vans.add(c.getVanId());
        Map<Integer, String> byVan;
        String failed = null;
        try {
            byVan = sync == null || vans.isEmpty() ? Map.of() : sync.lastSyncByVan(vans);
        } catch (RuntimeException err) {
            // "data as of" must not fail the counts it sits next to: show it as unknown
            com.iemr.tbmja.support.Log.warn("sync.dataAsOf_failed", com.iemr.tbmja.support.Log.err(err));
            byVan = Map.of();
            failed = "last sync could not be read";
        }
        String newest = null;
        String oldest = null;
        for (String t : byVan.values()) {
            if (newest == null || t.compareTo(newest) > 0) newest = t;
            if (oldest == null || t.compareTo(oldest) < 0) oldest = t;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("at", iso(newest));
        m.put("oldestTeamSyncAt", iso(oldest));
        m.put("teams", vans.size());
        m.put("teamsNeverSynced", vans.size() - byVan.size());
        m.put("source", "MAX(SyncedDate / synced_date) per van, tables in m_synctabledetail");
        if (failed != null) m.put("error", failed);
        return m;
    }

    // ---------------------------------------------------------------- last sync to central

    private record SyncInfo(Map<String, Map<String, Object>> perCamp, Map<String, Object> summary) { }

    /**
     * Per camp: {@code teamLastSyncAt} (van's last successful sync, {@link SyncService}),
     * {@code campDataLastSyncAt} (newest SyncedDate of the camp's visit rows), hours since, the
     * Fleet laptop counts when db_fleet is reachable, and a status:
     * NEVER_SYNCED (no synced row for the van), STALE (ongoing camp and no sync for staleHours, or
     * a held camp whose team has not synced since the camp's last day), else OK.
     */
    private SyncInfo syncInfo(List<CampView> rows) {
        Map<String, Map<String, Object>> perCamp = new LinkedHashMap<>();
        Set<Integer> vans = new LinkedHashSet<>();
        for (CampView v : rows) vans.add(v.camp().getVanId());
        Map<Integer, String> byVan = sync == null ? Map.of() : sync.lastSyncByVan(vans);
        // Fleet is optional: a failed Fleet read reports Fleet as unavailable, never fails the camp list
        Map<Integer, Map<String, Object>> fleet;
        String fleetError = null;
        try {
            fleet = sync == null ? Map.of() : sync.fleetByVan(vans);
        } catch (RuntimeException err) {
            com.iemr.tbmja.support.Log.warn("sync.fleet_failed", com.iemr.tbmja.support.Log.err(err));
            fleet = Map.of();
            fleetError = "Fleet data could not be read";
        }
        int staleHours = sync == null ? 24 : sync.staleHours();
        LocalDateTime t = now.get();

        String newest = null;
        String oldest = null;
        Set<Integer> never = new LinkedHashSet<>();
        Set<Integer> staleVans = new LinkedHashSet<>();
        long stale = 0;
        Long pending = null;
        Long failed = null;
        for (CampView v : rows) {
            Camp c = v.camp();
            String team = byVan.get(c.getVanId());
            Long hours = hoursSince(team, t);
            String status;
            if (team == null) {
                status = "NEVER_SYNCED";
                never.add(c.getVanId());
            } else if (v.status() == CampStatus.ONGOING) {
                status = hours != null && hours > staleHours ? "STALE" : "OK";
            } else {
                status = team.compareTo(c.getEndDate().toString()) < 0 ? "STALE" : "OK";
            }
            if ("STALE".equals(status)) {
                stale++;
                staleVans.add(c.getVanId());
            }
            if (team != null) {
                if (newest == null || team.compareTo(newest) > 0) newest = team;
                if (oldest == null || team.compareTo(oldest) < 0) oldest = team;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("teamLastSyncAt", iso(team));
            m.put("campDataLastSyncAt", iso(c.getSyncedAt()));
            m.put("hoursSinceSync", hours);
            m.put("status", status);
            Map<String, Object> laptop = fleet.get(c.getVanId());
            m.put("laptop", laptop);
            perCamp.put(c.getId(), m);
        }
        for (Map.Entry<Integer, Map<String, Object>> e : fleet.entrySet()) {
            Object p = e.getValue().get("pendingRows");
            Object f = e.getValue().get("failedRows");
            if (p != null) pending = (pending == null ? 0 : pending) + Num.l(p);
            if (f != null) failed = (failed == null ? 0 : failed) + Num.l(f);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("lastSyncAt", iso(newest));
        summary.put("oldestTeamSyncAt", iso(oldest));
        summary.put("teamsNeverSynced", never.size());
        summary.put("staleCamps", stale);
        summary.put("staleTeams", staleVans.size());   // distinct camp teams (vans) with a STALE camp
        summary.put("staleTeamIds", new ArrayList<>(staleVans));
        summary.put("staleHours", staleHours);
        summary.put("pendingRows", pending);
        summary.put("failedRows", failed);
        summary.put("fleetAvailable", !fleet.isEmpty());
        if (fleetError != null) summary.put("fleetError", fleetError);
        summary.put("checkedAt", t.withNano(0).toString());
        return new SyncInfo(perCamp, summary);
    }

    /** "yyyy-MM-dd HH:mm:ss" (as stored) to ISO "yyyy-MM-ddTHH:mm:ss". */
    private static String iso(String at) {
        return at == null ? null : at.replace(' ', 'T');
    }

    private static Long hoursSince(String at, LocalDateTime t) {
        if (at == null) return null;
        try {
            return Math.max(0, java.time.Duration.between(LocalDateTime.parse(at.replace(' ', 'T')), t).toHours());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static LocalDate day(Object v) {
        String s = Filters.dateStr(v);
        if (s.isEmpty()) throw new ApiError(400, "bad-date");
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new ApiError(400, "bad-date");
        }
    }
}
