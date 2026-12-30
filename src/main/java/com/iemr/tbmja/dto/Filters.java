package com.iemr.tbmja.dto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The request filter object "F" from the Node app. Mutable on purpose: scope rules and label
 * lookups fill it in exactly like the JS code did.
 */
public class Filters {

    private static final Pattern DAY = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    public String state = "";
    public String district = "";
    public String tu = "";
    public String facility = "";
    public String village = "";
    /** Camp team (m_van.VanID). */
    public String team = "";
    public String from = "";
    public String to = "";
    public String explore = "";
    public String tab = "";
    public String store = "";
    public String cat = "";
    public String q = "";
    /** Beneficiary list group (DB-22): ALL, M, F, T, U, PW, a0, a1, a5, a15, a30, a60, aU. "" = none. */
    public String group = "";
    /** Beneficiary list outcome (DB-22): scr, sym, cxr, tn, unscreened, or a follow-up list (TbIndicatorService.GAPS). "" = none. */
    public String outcome = "";
    /** "all" = no date limit; otherwise, with no from/to, the last 30 days are used. */
    public String dates = "";
    /** Camp statuses to keep, comma separated (CONDUCTED, ONGOING). "" = any. */
    public String campStatus = "";
    /**
     * Which date from / to are matched on: {@link #SCREENING} (the TB screening visit date) or
     * {@link #REGISTRATION} (the person's registration date). "" = each API's own date, as before.
     */
    public String dateBasis = "";

    public static final String SCREENING = "screening";
    public static final String REGISTRATION = "registration";

    /** One camp's team and dates: a record counts when its van and date fall inside one. */
    /** A matching camp: its van and village, and its first and last visit day (a bound, not every day in it). */
    public record CampWindow(int vanId, Integer villageId, String start, String end) { }

    /** Camps matching {@link #campStatus}; null = no camp limit, empty = nothing matches. */
    public List<CampWindow> campWindows = null;
    /**
     * The day {@link #campWindows}' statuses were derived on (CampService.statusDay of the camp rows' run), set when
     * the camps came from db_reporting and are too many for one parameter set each (CampService.MAX_CAMP_WINDOWS):
     * the queries then match the camps in SQL (Reporting.campMatch). "" = the windows are parameters.
     */
    public String campStatusDay = "";
    /**
     * The filters {@link #campWindows} were picked with (area, user states, team, dates), kept apart: a copy of these
     * filters may widen its own dates or team (e.g. the beneficiary list drops the dates) but keeps the same camps.
     */
    public Filters campScope = null;
    /** True when from/to were filled with the default range (not sent by the caller). */
    public boolean defaultDates = false;

    /** Role has no geography at all: every query returns nothing. */
    public boolean denyGeo = false;
    /** Nikshay state ids from the role when no state is picked. */
    public List<Integer> scopeStates = null;
    /** Camp Team Lead: allowed camp teams when no single team is picked. Null = no limit. */
    public List<Integer> scopeTeams = null;

    public static String dateStr(Object v) {
        String s = v == null ? "" : String.valueOf(v).trim();
        return DAY.matcher(s).matches() ? s : "";
    }

    /** "screening" / "registration" (any case); anything else = "" (each API's own date). */
    public static String dateBasis(Object v) {
        String s = v == null ? "" : String.valueOf(v).trim().toLowerCase(java.util.Locale.ROOT);
        return SCREENING.equals(s) || REGISTRATION.equals(s) ? s : "";
    }

    private static String str(Map<String, ?> query, String key) {
        Object v = query == null ? null : query.get(key);
        if (v instanceof String[] arr) v = arr.length > 0 ? arr[0] : null;
        if (v instanceof List<?> l) v = l.isEmpty() ? null : l.get(0);
        return v == null ? "" : String.valueOf(v);
    }

    /** geo.js parseFilters(query). Accepts request params or a JSON object. */
    public static Filters parse(Map<String, ?> query) {
        Filters f = new Filters();
        f.state = str(query, "state");
        f.district = str(query, "district");
        f.tu = str(query, "tu");
        f.facility = str(query, "facility");
        f.village = str(query, "village");
        f.team = str(query, "team");
        f.from = dateStr(str(query, "from"));
        f.to = dateStr(str(query, "to"));
        f.explore = str(query, "explore");
        f.tab = str(query, "tab");
        f.store = str(query, "store");
        f.cat = str(query, "cat");
        f.q = str(query, "q");
        f.group = str(query, "group").trim();
        f.outcome = str(query, "outcome").trim();
        f.dates = str(query, "dates").trim();
        f.campStatus = str(query, "campStatus").trim();
        f.dateBasis = dateBasis(str(query, "dateBasis"));
        return f;
    }

    public Filters copy() {
        Filters f = new Filters();
        f.state = state;
        f.district = district;
        f.tu = tu;
        f.facility = facility;
        f.village = village;
        f.team = team;
        f.from = from;
        f.to = to;
        f.explore = explore;
        f.tab = tab;
        f.store = store;
        f.cat = cat;
        f.q = q;
        f.group = group;
        f.outcome = outcome;
        f.dates = dates;
        f.campStatus = campStatus;
        f.dateBasis = dateBasis;
        f.campWindows = campWindows == null ? null : new ArrayList<>(campWindows);
        f.campStatusDay = campStatusDay;
        f.campScope = campScope;
        f.defaultDates = defaultDates;
        f.denyGeo = denyGeo;
        f.scopeStates = scopeStates == null ? null : new ArrayList<>(scopeStates);
        f.scopeTeams = scopeTeams == null ? null : new ArrayList<>(scopeTeams);
        return f;
    }

    public boolean hasGeo() {
        return !state.isEmpty() || !district.isEmpty() || !tu.isEmpty() || !facility.isEmpty() || !village.isEmpty();
    }

    /** True when results must be limited to camp teams (one picked, or the Camp Team Lead's set). */
    public boolean hasTeamLimit() {
        return !team.isEmpty() || scopeTeams != null;
    }

    public boolean hasScopeStates() {
        return scopeStates != null && !scopeStates.isEmpty();
    }

    /** True when a from or to date is set. */
    public boolean dated() {
        return !from.isEmpty() || !to.isEmpty();
    }

    /** cache.js filterCacheKey(name, F); a dateBasis is appended only when set, so the old keys stay the same. */
    public String cacheKey(String name) {
        return String.join("|",
                name, state, district, tu, facility, village, team, from, to,
                denyGeo ? "1" : "0",
                scopeStates == null ? "" : String.join(",", scopeStates.stream().map(String::valueOf).toList()),
                scopeTeams == null ? "" : "t" + String.join(",", scopeTeams.stream().map(String::valueOf).toList()),
                campWindows == null ? "" : "c" + campStatus + ":" + campWindows.hashCode() + ":" + campStatusDay)
                + (dateBasis.isEmpty() ? "" : "|b:" + dateBasis);
    }

    // Getters for templates (Thymeleaf reads bean properties).
    public String getState() { return state; }
    public String getDistrict() { return district; }
    public String getTu() { return tu; }
    public String getFacility() { return facility; }
    public String getVillage() { return village; }
    public String getTeam() { return team; }
    public String getFrom() { return from; }
    public String getTo() { return to; }
    public String getExplore() { return explore; }
    public String getTab() { return tab; }
    public String getStore() { return store; }
    public String getCat() { return cat; }
    public String getQ() { return q; }
    public boolean isDenyGeo() { return denyGeo; }
    public String getDates() { return dates; }
    public String getCampStatus() { return campStatus; }
    public String getDateBasis() { return dateBasis; }
}
