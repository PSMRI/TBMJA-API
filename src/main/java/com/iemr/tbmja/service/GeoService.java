package com.iemr.tbmja.service;

import com.iemr.tbmja.support.IdentityKeys;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.dto.SqlPart;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.support.DashCache;
import com.iemr.tbmja.support.Limits;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;

import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Geography filters, role scope and the SQL fragments that restrict people / facilities / users
 * to a place (geo.js). Filter ids are Nikshay ids; vans / PSM still carry AMRIT ids and are mapped
 * by state / district name.
 */
@Service
public class GeoService {

    private static final TypeReference<String> STRING = new TypeReference<>() { };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() { };
    private static final TypeReference<List<Map<String, Object>>> ROWS = new TypeReference<>() { };
    private static final int SUGGEST_LIMIT = 40;

    private final NativeQueryRepository db;
    private final DashCache cache;
    private final String I;
    private final String D;
    private final ProgramGeography program;

    /** No programme limit (code and tests that build the service by hand). */
    public GeoService(NativeQueryRepository db, DashCache cache) {
        this(db, cache, ProgramGeography.all());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GeoService(NativeQueryRepository db, DashCache cache, ProgramGeography program) {
        this.db = db;
        this.cache = cache;
        this.I = db.iemrDb();
        this.D = db.identityDb();
        this.program = program;
    }

    /** The programme's states / districts / TUs (see {@link ProgramGeography}). */
    /** db_reporting, when Spring provides it; services built by hand (tests) read the live tables only. */
    private com.iemr.tbmja.reporting.Reporting reporting;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setReporting(com.iemr.tbmja.reporting.Reporting reporting) {
        this.reporting = reporting;
    }

    public ProgramGeography program() {
        return program;
    }

    // ---------------------------------------------------------------- small SQL pieces

    public static String alive(String alias) {
        return "(" + alias + ".Deleted = 0 OR " + alias + ".Deleted IS NULL)";
    }

    public static String dateSql(String dateExpr, Filters F) {
        List<String> parts = new ArrayList<>();
        if (!F.from.isEmpty()) parts.add("AND " + dateExpr + " >= :from");
        if (!F.to.isEmpty()) parts.add("AND " + dateExpr + " < DATE_ADD(:to, INTERVAL 1 DAY)");
        return String.join(" ", parts);
    }

    public static Map<String, Object> filterParams(Filters F) {
        Map<String, Object> params = new LinkedHashMap<>();
        Long state = Num.posId(F.state);
        Long district = Num.posId(F.district);
        Long tu = Num.posId(F.tu);
        Long facility = Num.posId(F.facility);
        Long village = Num.posId(F.village);
        if (state != null) params.put("state", state);
        if (district != null) params.put("district", district);
        if (tu != null) params.put("tu", tu);
        if (facility != null) params.put("facility", facility);
        if (village != null) params.put("village", village);
        Long team = Num.posId(F.team);
        if (team != null) params.put("team", team);
        List<Integer> teams = F.scopeTeams == null ? List.of() : F.scopeTeams;
        for (int i = 0; i < teams.size(); i++) params.put("stm" + i, teams.get(i));
        if (!F.from.isEmpty()) params.put("from", F.from);
        if (!F.to.isEmpty()) params.put("to", F.to);
        List<Filters.CampWindow> camps = F.campWindows == null ? List.of() : F.campWindows;
        for (int i = 0; i < camps.size(); i++) {
            params.put("cv" + i, camps.get(i).vanId());
            params.put("cs" + i, camps.get(i).start());
            params.put("ce" + i, camps.get(i).end());
        }
        if (F.villageName != null && !F.villageName.isEmpty()) params.put("villageName", F.villageName);
        if (F.stateName != null && !F.stateName.isEmpty()) params.put("stateName", F.stateName);
        if (F.districtName != null && !F.districtName.isEmpty()) params.put("districtName", F.districtName);
        List<String> names = F.scopeStateNames == null ? List.of() : F.scopeStateNames;
        for (int i = 0; i < names.size(); i++) params.put("sstn" + i, names.get(i));
        return params;
    }

    /** AMRIT StateID for vans / PSM — those tables still store AMRIT ids, not Nikshay. */
    private String amritStateIds(String idsSql) {
        return "SELECT s.StateID\n    FROM " + I + ".m_state s\n    JOIN " + I + ".m_nikshay_state n ON LOWER(TRIM(s.StateName)) = LOWER(TRIM(n.StateName))\n"
                + "    WHERE " + alive("n") + " AND n.NikshayStateID IN (" + idsSql + ")";
    }

    private String amritDistrictIds(String idsSql) {
        return "SELECT a.DistrictID\n    FROM " + I + ".m_district a\n"
                + "    JOIN " + I + ".m_state s ON s.StateID = a.StateID\n"
                + "    JOIN " + I + ".m_nikshay_state n ON LOWER(TRIM(s.StateName)) = LOWER(TRIM(n.StateName))\n"
                + "    JOIN " + I + ".m_nikshay_district nd ON nd.NikshayStateID = n.NikshayStateID\n"
                + "      AND LOWER(TRIM(a.DistrictName)) = LOWER(TRIM(nd.DistrictName))\n"
                + "    WHERE " + alive("nd") + " AND nd.NikshayDistrictID IN (" + idsSql + ")";
    }

    private static String notAssam(String alias) {
        return "(" + alias + ".PermState IS NULL OR " + alias + ".PermState NOT LIKE '%assam%')";
    }

    /**
     * The person's place as a village id: {@code <col> IN (Nikshay villages under the picked
     * area)}. STOP-TB saves the Nikshay village id the camp selected in
     * i_beneficiaryaddress.PermVillageId (app: districtBranchID = village id; Identity-API:
     * setPermVillageId) and in i_ben_flow_outreach.villageID, so ids are compared, not names.
     * Returns null when F has no place limit. Params: state..village from {@link #filterParams},
     * scope states as :vst0..
     */
    String villageIdCond(String col, Filters F, Map<String, Object> params) {
        if (!F.village.isEmpty()) return Num.posId(F.village) == null ? "1 = 0" : col + " = :village";
        // NO_SEMIJOIN: build the village set once. Flattened into a semijoin, MySQL may start from the
        // few TU / facility rows and cross-join every mapping row with them, repeating the per-row
        // address / details lookups (IdentityKeys) once per TU (20 s instead of 1.5 s on a district).
        String chain = "SELECT /*+ NO_SEMIJOIN() */ v.NikshayVillageID FROM " + I + ".m_nikshay_village v";
        if (!F.facility.isEmpty()) {
            return col + " IN (" + chain + "\n      WHERE " + alive("v") + " AND v.NikshayFacilityID = :facility)";
        }
        chain += "\n      JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID";
        if (!F.tu.isEmpty()) {
            return col + " IN (" + chain + "\n      WHERE " + alive("v") + " AND " + alive("f") + " AND f.NikshayTUID = :tu)";
        }
        chain += "\n      JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID";
        String alive3 = alive("v") + " AND " + alive("f") + " AND " + alive("t");
        if (!F.district.isEmpty()) {
            return col + " IN (" + chain + "\n      WHERE " + alive3 + " AND t.NikshayDistrictID = :district)";
        }
        chain += "\n      JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID";
        String alive4 = alive3 + " AND " + alive("d");
        if (!F.state.isEmpty()) {
            return col + " IN (" + chain + "\n      WHERE " + alive4 + " AND d.NikshayStateID = :state)";
        }
        if (F.hasScopeStates()) {
            List<String> ph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("vst" + i, F.scopeStates.get(i));
                ph.add(":vst" + i);
            }
            return col + " IN (" + chain + "\n      WHERE " + alive4 + " AND d.NikshayStateID IN (" + String.join(",", ph) + "))";
        }
        return null;
    }

    /**
     * Camp team limit on a VanID column: "" when there is none, else {@code AND col = :team} or
     * {@code AND col IN (:stm0, ...)}. Params come from {@link #filterParams}.
     */
    public static String teamSql(String vanCol, Filters F) {
        if (!F.team.isEmpty()) return Num.posId(F.team) == null ? "AND 1 = 0" : "AND " + vanCol + " = :team";
        if (F.scopeTeams == null) return "";
        if (F.scopeTeams.isEmpty()) return "AND 1 = 0";
        List<String> ph = new ArrayList<>();
        for (int i = 0; i < F.scopeTeams.size(); i++) ph.add(":stm" + i);
        return "AND " + vanCol + " IN (" + String.join(",", ph) + ")";
    }

    /**
     * Camp status limit on a mapping row: "" when there is none, else the row's van and date must
     * fall inside one of the matching camps. Params cv/cs/ce come from {@link #filterParams}.
     */
    public static String campSql(String vanCol, String dateCol, Filters F) {
        if (F.campWindows == null) return "";
        if (F.campWindows.isEmpty()) return "AND 1 = 0";
        List<String> ors = new ArrayList<>();
        for (int i = 0; i < F.campWindows.size(); i++) {
            ors.add("(" + vanCol + " = :cv" + i + " AND " + dateCol + " >= :cs" + i
                    + " AND " + dateCol + " < DATE_ADD(:ce" + i + ", INTERVAL 1 DAY))");
        }
        return "AND (" + String.join(" OR ", ors) + ")";
    }

    /** Camp status limit for a joined address row: the person was registered at a matching camp. */
    private String campAddressSql(String alias, Filters F) {
        if (F.campWindows == null) return "";
        if (F.campWindows.isEmpty()) return "AND 1 = 0";
        return "AND " + IdentityKeys.ownerExists(D, alias, "cm", campSql("cm.VanID", "cm.CreatedDate", F));
    }

    /** Camp team limit for a joined address row: the person was registered by an allowed van. */
    private String teamAddressSql(String alias, Filters F) {
        if (!F.hasTeamLimit()) return "";
        return "AND " + IdentityKeys.ownerExists(D, alias, "tm", teamSql("tm.VanID", F));
    }

    // ---------------------------------------------------------------- label lookups

    private String cachedName(String key, String sql, Map<String, Object> params) {
        String name = cache.once("geo-name:" + key, cache.geoLabelTtlMs(), STRING, () -> {
            List<Map<String, Object>> rows = NativeQueryRepository.checked("geo.cachedName", () -> db.iemr(sql, params));
            Object n = rows.isEmpty() ? null : rows.get(0).get("name");
            return n == null ? "" : String.valueOf(n).trim();
        });
        return name == null ? "" : name;
    }

    /** Fills F.villageName / stateName / districtName / scopeStateNames once. Thread-safe per F. */
    public void resolveGeoLabels(Filters F) {
        synchronized (F) {
            if (F.labelsReady) return;
            if (!F.village.isEmpty() && F.villageName == null) {
                F.villageName = cachedName("v:" + F.village,
                        "SELECT LOWER(TRIM(n.VillageName)) name FROM " + I + ".m_nikshay_village n WHERE n.NikshayVillageID = :id LIMIT 1",
                        idParam(F.village));
            }
            if (!F.state.isEmpty() && F.stateName == null) {
                F.stateName = cachedName("s:" + F.state,
                        "SELECT n.StateName name FROM " + I + ".m_nikshay_state n WHERE " + alive("n") + " AND n.NikshayStateID = :id LIMIT 1",
                        idParam(F.state));
            }
            if (!F.district.isEmpty() && F.districtName == null) {
                F.districtName = cachedName("d:" + F.district,
                        "SELECT nd.DistrictName name FROM " + I + ".m_nikshay_district nd WHERE " + alive("nd") + " AND nd.NikshayDistrictID = :id LIMIT 1",
                        idParam(F.district));
            }
            if (F.hasScopeStates() && F.scopeStateNames == null) {
                List<Long> ids = F.scopeStates.stream().map(Num::posId).filter(Objects::nonNull).toList();
                String key = "geo-name:scope:" + ids.stream().map(String::valueOf).collect(Collectors.joining(","));
                F.scopeStateNames = cache.once(key, cache.geoLabelTtlMs(), STRINGS, () -> {
                    if (ids.isEmpty()) return List.<String>of();
                    Map<String, Object> params = new LinkedHashMap<>();
                    String ph = placeholders(ids, "id", params);
                    List<Map<String, Object>> rows = NativeQueryRepository.checked("geo.scopeStateNames", () -> db.iemr(
                            "SELECT n.StateName name FROM " + I + ".m_nikshay_state n\n           WHERE " + alive("n")
                                    + " AND n.NikshayStateID IN (" + ph + ")", params));
                    LinkedHashSet<String> names = new LinkedHashSet<>();
                    for (Map<String, Object> r : rows) {
                        String n = r.get("name") == null ? "" : String.valueOf(r.get("name")).trim();
                        if (!n.isEmpty()) names.add(n);
                    }
                    return new ArrayList<>(names);
                });
            }
            F.labelsReady = true;
        }
    }

    private static Map<String, Object> idParam(String v) {
        Map<String, Object> p = new HashMap<>();
        p.put("id", Num.posId(v));
        return p;
    }

    private static String placeholders(Collection<?> ids, String prefix, Map<String, Object> params) {
        List<String> ph = new ArrayList<>();
        int i = 0;
        for (Object id : ids) {
            String k = prefix + i++;
            params.put(k, id);
            ph.add(":" + k);
        }
        return String.join(",", ph);
    }

    private List<String> addressConds(String alias, Filters F, Map<String, Object> params) {
        String c = villageIdCond(alias + ".PermVillageId", F, params);
        return c == null ? List.of() : List.of(c);
    }

    private List<String> vanConds(String vanAlias, String psmAlias, Filters F) {
        List<String> parts = new ArrayList<>();
        if (!F.state.isEmpty()) {
            parts.add("(" + vanAlias + ".StateID IN (" + amritStateIds(":state") + ") OR " + psmAlias + ".StateID IN (" + amritStateIds(":state") + "))");
        }
        if (!F.district.isEmpty()) parts.add(vanAlias + ".DistrictID IN (" + amritDistrictIds(":district") + ")");
        return parts;
    }

    /**
     * Permanent address: the mapping's own address row (IdentityKeys.address).
     * Van-pair copies can show a different PermVillage than the identity row.
     */
    private String addressExistsSql(String benCol, String extraAnd, Filters F) {
        return "EXISTS (\n    SELECT 1\n    FROM " + D + ".i_beneficiarymapping gm\n"
                + "    INNER JOIN " + D + ".i_beneficiaryaddress ga\n"
                + "      ON " + IdentityKeys.address(D, "ga", "gm") + "\n     AND ga.Deleted = 0\n"
                + "    WHERE gm.BenRegId = " + benCol + "\n"
                + "      AND gm.BenRegId IS NOT NULL\n"
                + "      AND " + notAssam("ga") + "\n"
                + "      " + dateSql("gm.CreatedDate", F) + "\n"
                + "      " + campSql("gm.VanID", "gm.CreatedDate", F) + "\n"
                + "      " + extraAnd + "\n  )";
    }

    private String vanExistsSql(String vanCol, String extraAnd) {
        return "EXISTS (\n    SELECT 1 FROM " + I + ".m_van v\n"
                + "    LEFT JOIN " + I + ".m_facility f ON f.FacilityID = v.FacilityID\n"
                + "    LEFT JOIN " + I + ".m_providerservicemapping psm ON psm.ProviderServiceMapID = v.ProviderServiceMapID\n"
                + "    WHERE v.VanID = " + vanCol + "\n      " + extraAnd + "\n  )";
    }

    // ---------------------------------------------------------------- public fragments

    /** WHERE fragment when mapping + permanent address are already joined as {@code alias}. */
    public SqlPart permFilterSql(Filters F, String alias) {
        Map<String, Object> params = filterParams(F);
        if (F.denyGeo) return new SqlPart("AND 1 = 0", params, "");
        List<String> parts = new ArrayList<>();
        parts.add(notAssam(alias));
        parts.addAll(addressConds(alias, F, params));
        return new SqlPart("AND " + String.join(" AND ", parts) + " " + teamAddressSql(alias, F) + " " + campAddressSql(alias, F),
                params, "");
    }

    /**
     * Village / facility / TU use the permanent address village id only — vans have no village.
     * State / district may still match a van when the person has no address row.
     */
    public SqlPart personGeoSql(Filters F, String benCol, String vanCol, String psmCol) {
        resolveGeoLabels(F);
        boolean placeLevel = !F.village.isEmpty() || !F.facility.isEmpty() || !F.tu.isEmpty();
        if (F.denyGeo) return new SqlPart("AND 1 = 0", new LinkedHashMap<>());
        if (!F.hasGeo() && F.hasScopeStates()) {
            Map<String, Object> params = filterParams(F);
            List<String> sph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("sst" + i, F.scopeStates.get(i));
                sph.add(":sst" + i);
            }
            String ins = String.join(",", sph);
            List<String> bits = new ArrayList<>();
            if (benCol != null) {
                String byVillage = villageIdCond("ga.PermVillageId", F, params);
                bits.add(addressExistsSql(benCol, (byVillage != null ? "AND " + byVillage : "AND 1 = 0")
                        + " " + teamSql("gm.VanID", F), F));
            }
            if (vanCol != null) {
                bits.add(vanExistsSql(vanCol, "AND (v.StateID IN (" + amritStateIds(ins) + ") OR psm.StateID IN (" + amritStateIds(ins) + "))"
                        + " " + teamSql("v.VanID", F)));
            }
            if (psmCol != null && !F.hasTeamLimit()) {
                bits.add("EXISTS (\n        SELECT 1 FROM " + I + ".m_providerservicemapping psm\n"
                        + "        WHERE psm.ProviderServiceMapID = " + psmCol + "\n"
                        + "          AND psm.StateID IN (" + amritStateIds(ins) + ")\n      )");
            }
            if (bits.isEmpty()) return new SqlPart("AND 1 = 0", new LinkedHashMap<>());
            return new SqlPart("AND (" + String.join(" OR ", bits) + ")", params);
        }
        if (!F.hasGeo()) {
            if (benCol != null) return new SqlPart("AND " + addressExistsSql(benCol, teamSql("gm.VanID", F), F), filterParams(F));
            if (vanCol != null && F.hasTeamLimit()) {
                return new SqlPart("AND " + vanExistsSql(vanCol, teamSql("v.VanID", F)), filterParams(F));
            }
            if (F.hasTeamLimit()) return new SqlPart("AND 1 = 0", new LinkedHashMap<>());
            return new SqlPart("", new LinkedHashMap<>());
        }
        Map<String, Object> params = filterParams(F);
        List<String> addr = addressConds("ga", F, params);
        List<String> bits = new ArrayList<>();
        if (benCol != null) {
            bits.add(addressExistsSql(benCol, (addr.isEmpty() ? "" : "AND " + String.join(" AND ", addr))
                    + " " + teamSql("gm.VanID", F), F));
        }
        if (!placeLevel) {
            List<String> van = vanConds("v", "psm", F);
            if (vanCol != null && !van.isEmpty()) {
                bits.add(vanExistsSql(vanCol, "AND " + String.join(" AND ", van) + " " + teamSql("v.VanID", F)));
            }
            if (psmCol != null && !F.state.isEmpty() && !F.hasTeamLimit()) {
                bits.add("EXISTS (\n        SELECT 1 FROM " + I + ".m_providerservicemapping psm\n"
                        + "        WHERE psm.ProviderServiceMapID = " + psmCol + "\n"
                        + "          AND psm.StateID IN (" + amritStateIds(":state") + ")\n      )");
            }
        }
        if (bits.isEmpty()) return new SqlPart(placeLevel ? "AND 1 = 0" : "", params);
        return new SqlPart("AND (" + String.join(" OR ", bits) + ")", params);
    }

    public SqlPart facilityWhere(Filters F, String alias) {
        if (F.denyGeo) return new SqlPart("1 = 0", new LinkedHashMap<>());
        Map<String, Object> params = filterParams(F);
        List<String> parts = new ArrayList<>();
        parts.add(alive(alias));
        if (F.hasScopeStates() && F.state.isEmpty()) {
            List<String> sph = new ArrayList<>();
            for (int i = 0; i < F.scopeStates.size(); i++) {
                params.put("sst" + i, F.scopeStates.get(i));
                sph.add(":sst" + i);
            }
            parts.add("EXISTS (\n      SELECT 1 FROM " + I + ".m_providerservicemapping psm\n"
                    + "      WHERE psm.ProviderServiceMapID = " + alias + ".ProviderServiceMapID\n"
                    + "        AND psm.StateID IN (" + amritStateIds(String.join(",", sph)) + ")\n    )");
        }
        if (!F.state.isEmpty()) {
            parts.add("EXISTS (\n      SELECT 1 FROM " + I + ".m_providerservicemapping psm\n"
                    + "      WHERE psm.ProviderServiceMapID = " + alias + ".ProviderServiceMapID\n"
                    + "        AND psm.StateID IN (" + amritStateIds(":state") + ")\n    )");
        }
        if (!F.district.isEmpty()) parts.add(alias + ".DistrictID IN (" + amritDistrictIds(":district") + ")");
        return new SqlPart(String.join(" AND ", parts), params);
    }

    public SqlPart userGeoSql(Filters F, String userAlias) {
        if (F.state.isEmpty()) return new SqlPart("", new LinkedHashMap<>());
        Map<String, Object> params = filterParams(F);
        return new SqlPart("AND EXISTS (\n      SELECT 1 FROM " + I + ".m_userservicerolemapping r\n"
                + "      LEFT JOIN " + I + ".m_providerservicemapping psm ON psm.ProviderServiceMapID = r.ProviderServiceMapID\n"
                + "      WHERE r.UserID = " + userAlias + ".UserID\n"
                + "        AND " + alive("r") + "\n"
                + "        AND (r.StateID IN (" + amritStateIds(":state") + ") OR psm.StateID IN (" + amritStateIds(":state") + "))\n    )", params);
    }

    // ---------------------------------------------------------------- role scope

    private static Integer intOrNull(String v) {
        try {
            return v == null || v.isBlank() ? null : (int) Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Camp teams that worked in the picked village, for the filter bar's last level
     * (state, district, TU, PHI, village, then team). Busiest team first.
     *
     * <p>"Worked in the village" means the team (van) registered at least one person whose
     * permanent address is that village. There is no camp-plan table in the database yet; when one
     * exists (BRD MP-02, assigned camp team per village camp), switch this query to it.</p>
     *
     * <p>Returns an empty list until a village is picked.</p>
     */
    public List<Map<String, Object>> villageTeamOptions(Filters F, String q, int limit) {
        if (F.village.isEmpty() || F.denyGeo) return new ArrayList<>();
        // Geography only: the team pick itself must not narrow its own list.
        Filters geoOnly = F.copy();
        geoOnly.team = "";
        geoOnly.scopeTeams = null;
        SqlPart geo = permFilterSql(geoOnly, "ad");
        Map<String, Object> params = geo.paramsCopy();
        String like = "";
        if (q != null && !q.isBlank()) {
            params.put("q", "%" + q.trim().replaceAll("[%_]", "") + "%");
            like = "AND v.VanName LIKE :q";
        }
        String likeSql = like;
        List<Map<String, Object>> fast = reporting == null ? null : reporting.attempt("filters.villageTeams", () -> {
            // the same people from db_reporting.tbmja_fact_ben_map (mapWhere = permFilterSql), counted per van
            Map<String, Object> p = new LinkedHashMap<>(params);
            return db.iemr("SELECT v.VanID id, IFNULL(NULLIF(TRIM(v.VanName),''), CONCAT('Van ', v.VanID)) name,\n"
                    + "       COUNT(DISTINCT m.ben_reg_id) registered\n"
                    + "FROM " + reporting.table("tbmja_fact_ben_map") + " m\n"
                    + "INNER JOIN " + I + ".m_van v ON v.VanID = m.van_id\n"
                    + "WHERE 1 = 1 " + reporting.mapWhere(geoOnly, "m", p) + "\n"
                    + "  " + likeSql + "\n"
                    + "GROUP BY v.VanID, v.VanName\n"
                    + "ORDER BY registered DESC, name\n"
                    + "LIMIT " + limit, p);
        });
        if (fast != null) return new ArrayList<>(fast);
        String sql = "SELECT v.VanID id, IFNULL(NULLIF(TRIM(v.VanName),''), CONCAT('Van ', v.VanID)) name,\n"
                + "       COUNT(DISTINCT mp.BenRegId) registered\n"
                + "FROM " + D + ".i_beneficiarymapping mp\n"
                + "INNER JOIN " + D + ".i_beneficiaryaddress ad ON " + IdentityKeys.address(D, "ad", "mp") + " AND ad.Deleted = 0\n"
                + "INNER JOIN " + I + ".m_van v ON v.VanID = mp.VanID\n"
                + geo.joinSql() + "\n"
                + "WHERE mp.Deleted = 0 AND mp.BenRegId IS NOT NULL " + geo.sql() + "\n"
                + "  " + like + "\n"
                + "GROUP BY v.VanID, v.VanName\n"
                + "ORDER BY registered DESC, name\n"
                + "LIMIT " + limit;
        return new ArrayList<>(NativeQueryRepository.checked("filters.villageTeams", () -> db.iemr(sql, params)));
    }

    // ---------------------------------------------------------------- filter dropdowns

    @SuppressWarnings("unchecked")
    public Map<String, List<Map<String, Object>>> filterOptions(Filters F) {
        Map<String, Object> params = filterParams(F);

        List<Object> three = Par.all(
                () -> NativeQueryRepository.checked("filters.states", () -> db.iemr(
                        "SELECT n.NikshayStateID id, n.StateName name, n.NikshayCode code\n       FROM " + I + ".m_nikshay_state n\n"
                                + "       WHERE " + alive("n") + " " + program.andIn("n.NikshayStateID", program.states()) + "\n"
                                + "       ORDER BY n.StateName\n       LIMIT " + Limits.STATES, params)),
                () -> NativeQueryRepository.checked("filters.districts", () -> db.iemr(
                        "SELECT d.NikshayDistrictID id, d.DistrictName name, d.NikshayStateID state\n       FROM " + I + ".m_nikshay_district d\n"
                                + "       WHERE " + alive("d") + " " + program.andIn("d.NikshayDistrictID", program.districts()) + "\n         " + (!F.state.isEmpty() ? "AND d.NikshayStateID = :state" : "AND 1 = 0") + "\n"
                                + "\n       ORDER BY d.DistrictName\n       LIMIT " + Limits.DISTRICTS, params)),
                () -> NativeQueryRepository.checked("filters.tus", () -> db.iemr(
                        "SELECT t.NikshayTUID id, t.TUName name, t.NikshayDistrictID district\n       FROM " + I + ".m_nikshay_tu t\n"
                                + "       WHERE " + alive("t") + " " + program.andIn("t.NikshayTUID", program.tus()) + "\n         " + (!F.district.isEmpty() ? "AND t.NikshayDistrictID = :district" : "AND 1 = 0") + "\n"
                                + "\n       ORDER BY t.TUName\n       LIMIT " + Limits.TUS, params)));
        List<Map<String, Object>> states = (List<Map<String, Object>>) three.get(0);
        List<Map<String, Object>> districts = (List<Map<String, Object>>) three.get(1);
        List<Map<String, Object>> tus = (List<Map<String, Object>>) three.get(2);

        // A district outside the state's list (or sent without a state) is dropped, and so are the
        // TUs listed under it: the TU dropdown only shows the TUs of a kept district.
        if (!F.district.isEmpty() && districts.stream().noneMatch(d -> idEq(d, F.district))) {
            F.district = "";
            tus = new ArrayList<>();
        }
        if (!F.tu.isEmpty() && tus.stream().noneMatch(t -> idEq(t, F.tu))) F.tu = "";

        List<Map<String, Object>> facilities = new ArrayList<>();
        if (!F.tu.isEmpty()) {
            facilities = new ArrayList<>(NativeQueryRepository.checked("filters.facilities", () -> db.iemr(
                    "SELECT f.NikshayFacilityID id, f.FacilityName name, f.FacilityCode code, f.NikshayTUID tu\n       FROM " + I + ".m_nikshay_facility f\n"
                            + "       WHERE " + alive("f") + "\n         AND f.NikshayTUID = :tu\n"
                            + "       ORDER BY f.FacilityName\n       LIMIT " + Limits.FACILITIES,
                    params)));
        }
        List<Map<String, Object>> villages = new ArrayList<>();
        if (!F.facility.isEmpty()) {
            villages = new ArrayList<>(NativeQueryRepository.checked("filters.villages", () -> db.iemr(
                    "SELECT v.NikshayVillageID id, v.VillageName name, v.NikshayFacilityID facility\n       FROM " + I + ".m_nikshay_village v\n"
                            + "       WHERE " + alive("v") + "\n         AND v.NikshayFacilityID = :facility\n"
                            + "       ORDER BY v.VillageName\n       LIMIT " + Limits.VILLAGES,
                    params)));
        }

        if (!F.facility.isEmpty() && facilities.stream().noneMatch(f -> idEq(f, F.facility))) {
            List<Map<String, Object>> extra = NativeQueryRepository.checked("filters.facilityExtra", () -> db.iemr(
                    "SELECT NikshayFacilityID id, FacilityName name, FacilityCode code, NikshayTUID tu\n       FROM " + I + ".m_nikshay_facility\n"
                            + "       WHERE NikshayFacilityID = :facility\n       LIMIT 1", params));
            if (!extra.isEmpty()) facilities.add(0, extra.get(0));
            else F.facility = "";
        }
        if (!F.village.isEmpty() && villages.stream().noneMatch(v -> idEq(v, F.village))) {
            List<Map<String, Object>> extra = NativeQueryRepository.checked("filters.villageExtra", () -> db.iemr(
                    "SELECT NikshayVillageID id, VillageName name, NikshayFacilityID facility\n       FROM " + I + ".m_nikshay_village\n"
                            + "       WHERE NikshayVillageID = :village\n       LIMIT 1", params));
            if (!extra.isEmpty()) villages.add(0, extra.get(0));
            else F.village = "";
        }

        Map<String, List<Map<String, Object>>> valid = new LinkedHashMap<>();
        valid.put("states", states);
        valid.put("districts", districts);
        valid.put("tus", tus);
        valid.put("facilities", facilities);
        valid.put("villages", villages);
        valid.put("blocks", new ArrayList<>());
        valid.put("phis", new ArrayList<>());

        if (!F.district.isEmpty() && districts.stream().noneMatch(d -> idEq(d, F.district))) F.district = "";
        if (!F.tu.isEmpty() && tus.stream().noneMatch(t -> idEq(t, F.tu))) F.tu = "";
        if (!F.facility.isEmpty() && facilities.stream().noneMatch(f -> idEq(f, F.facility))) F.facility = "";

        // Camp team is the last level: only listed once a village is picked (after the checks
        // above, so the list matches the village actually in use).
        List<Map<String, Object>> teams = villageTeamOptions(F, "", Limits.VILLAGES);
        if (!F.team.isEmpty() && teams.stream().noneMatch(t -> idEq(t, F.team))) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("team", Num.posId(F.team));
            List<Map<String, Object>> extra = Num.posId(F.team) == null ? List.of() : NativeQueryRepository.checked("filters.teamExtra",
                    () -> db.iemr("SELECT VanID id, IFNULL(NULLIF(TRIM(VanName),''), CONCAT('Van ', VanID)) name\n"
                            + "FROM " + I + ".m_van WHERE VanID = :team LIMIT 1", p));
            // Keep a picked team visible even if it sits outside the listed district (results are
            // geography AND team, so nothing leaks).
            if (!extra.isEmpty()) teams.add(0, extra.get(0));
        }
        valid.put("teams", teams);
        return valid;
    }

    private static boolean idEq(Map<String, Object> row, String id) {
        return String.valueOf(row.get("id")).equals(id);
    }

    public List<Map<String, Object>> suggestFilterOptions(Filters F, String level, String q) {
        Map<String, Object> params = filterParams(F);
        String needle = q == null ? "" : q.trim();
        if (!needle.isEmpty()) params.put("q", "%" + needle.replaceAll("[%_]", "") + "%");
        String like = needle.isEmpty() ? "" : "LIKE :q";

        List<Map<String, Object>> rows = NativeQueryRepository.checked("filters.suggest", () -> {
            switch (level == null ? "" : level) {
                case "state":
                    return db.iemr("SELECT n.NikshayStateID id, n.StateName name\n         FROM " + I + ".m_nikshay_state n\n"
                            + "         WHERE " + alive("n") + " " + program.andIn("n.NikshayStateID", program.states()) + "\n"
                            + "           " + (like.isEmpty() ? "" : "AND n.StateName " + like) + "\n"
                            + "         ORDER BY n.StateName\n         LIMIT " + SUGGEST_LIMIT, params);
                case "district":
                    if (F.state.isEmpty()) return List.<Map<String, Object>>of();
                    return db.iemr("SELECT d.NikshayDistrictID id, d.DistrictName name\n         FROM " + I + ".m_nikshay_district d\n"
                            + "         WHERE " + alive("d") + " " + program.andIn("d.NikshayDistrictID", program.districts()) + " AND d.NikshayStateID = :state\n"
                            + "           " + (like.isEmpty() ? "" : "AND d.DistrictName " + like) + "\n"
                            + "         ORDER BY d.DistrictName\n         LIMIT " + SUGGEST_LIMIT, params);
                case "tu":
                    if (F.district.isEmpty()) return List.<Map<String, Object>>of();
                    return db.iemr("SELECT t.NikshayTUID id, t.TUName name\n         FROM " + I + ".m_nikshay_tu t\n"
                            + "         WHERE " + alive("t") + " " + program.andIn("t.NikshayTUID", program.tus()) + " AND t.NikshayDistrictID = :district\n"
                            + "           " + (like.isEmpty() ? "" : "AND t.TUName " + like) + "\n"
                            + "         ORDER BY t.TUName\n         LIMIT " + SUGGEST_LIMIT, params);
                case "facility":
                    if (F.tu.isEmpty()) return List.<Map<String, Object>>of();
                    return db.iemr("SELECT f.NikshayFacilityID id, f.FacilityName name\n         FROM " + I + ".m_nikshay_facility f\n"
                            + "         WHERE " + alive("f") + " AND f.NikshayTUID = :tu\n"
                            + "           " + (like.isEmpty() ? "" : "AND (f.FacilityName " + like + " OR f.FacilityCode " + like + ")") + "\n"
                            + "         ORDER BY f.FacilityName\n         LIMIT " + SUGGEST_LIMIT, params);
                case "village":
                    if (F.facility.isEmpty()) return List.<Map<String, Object>>of();
                    return db.iemr("SELECT v.NikshayVillageID id, v.VillageName name\n         FROM " + I + ".m_nikshay_village v\n"
                            + "         WHERE " + alive("v") + " AND v.NikshayFacilityID = :facility\n"
                            + "           " + (like.isEmpty() ? "" : "AND v.VillageName " + like) + "\n"
                            + "         ORDER BY v.VillageName\n         LIMIT " + SUGGEST_LIMIT, params);
                case "team":
                    return villageTeamOptions(F, needle, SUGGEST_LIMIT);
                default:
                    return List.<Map<String, Object>>of();
            }
        });

        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", String.valueOf(r.get("id")));
            m.put("name", r.get("name") == null ? "" : r.get("name"));
            out.add(m);
        }
        return out;
    }

    /**
     * Adds a readable {@code label} ("Maharashtra · Pune · Haveli TU · PHI Wagholi") plus per-level
     * names to area rows with stateId / districtId / tuId / facilityId / villageId / teamId.
     */
    public List<Map<String, Object>> lookupGeoNames(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return new ArrayList<>();
        List<Map<String, Object>> labeled = new ArrayList<>();
        for (Map<String, Object> g : rows) labeled.add(new LinkedHashMap<>(g));
        String[][] levels = {
                {"stateId", "stateName", "SELECT NikshayStateID id, StateName name FROM " + I + ".m_nikshay_state", "NikshayStateID"},
                {"districtId", "districtName", "SELECT NikshayDistrictID id, DistrictName name FROM " + I + ".m_nikshay_district", "NikshayDistrictID"},
                {"tuId", "tuName", "SELECT NikshayTUID id, TUName name FROM " + I + ".m_nikshay_tu", "NikshayTUID"},
                {"facilityId", "facilityName", "SELECT NikshayFacilityID id, FacilityName name FROM " + I + ".m_nikshay_facility", "NikshayFacilityID"},
                {"villageId", "villageName", "SELECT NikshayVillageID id, VillageName name FROM " + I + ".m_nikshay_village", "NikshayVillageID"},
                {"teamId", "teamName", "SELECT VanID id, VanName name FROM " + I + ".m_van", "VanID"},
        };
        for (String[] lv : levels) {
            Map<Long, Object> names = loadNameMap(labeled, lv[0], lv[2], lv[3]);
            for (Map<String, Object> g : labeled) {
                long id = Num.l(g.get(lv[0]));
                if (id > 0) g.put(lv[1], names.containsKey(id) ? names.get(id) : String.valueOf(id));
            }
        }
        for (Map<String, Object> g : labeled) {
            List<String> parts = new ArrayList<>();
            for (String[] lv : levels) {
                Object n = g.get(lv[1]);
                if (n != null) parts.add((lv[0].equals("teamId") ? "Team " : "") + n);
            }
            g.put("label", parts.isEmpty() ? "—" : String.join(" · ", parts));
        }
        return labeled;
    }

    private Map<Long, Object> loadNameMap(List<Map<String, Object>> rows, String key, String sql, String col) {
        LinkedHashSet<Long> uniq = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) {
            long v = Num.l(r.get(key));
            if (v > 0) uniq.add(v);
        }
        Map<Long, Object> out = new HashMap<>();
        if (uniq.isEmpty()) return out;
        Map<String, Object> params = new LinkedHashMap<>();
        String ph = placeholders(uniq, "g", params);
        List<Map<String, Object>> found = NativeQueryRepository.optional("geo.lookupNames", () -> db.iemr(sql + " WHERE " + col + " IN (" + ph + ")", params), List.of());
        for (Map<String, Object> r : found) out.put(Num.l(r.get("id")), r.get("name"));
        return out;
    }

    public static Map<String, String> filterNames(Filters F, Map<String, List<Map<String, Object>>> opts) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("state", nameFor(opts.get("states"), F.state));
        m.put("district", nameFor(opts.get("districts"), F.district));
        m.put("tu", nameFor(opts.get("tus"), F.tu));
        m.put("facility", nameFor(opts.get("facilities"), F.facility));
        m.put("village", nameFor(opts.get("villages"), F.village));
        m.put("team", nameFor(opts.get("teams"), F.team));
        return m;
    }

    private static String nameFor(List<Map<String, Object>> rows, String id) {
        if (rows == null) return null;
        for (Map<String, Object> r : rows) {
            if (String.valueOf(r.get("id")).equals(id)) return r.get("name") == null ? null : String.valueOf(r.get("name"));
        }
        return null;
    }
}
