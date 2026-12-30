package com.iemr.tbmja.reporting;

import java.util.ArrayList;
import java.util.List;

/**
 * The statements of one db_reporting rebuild, in order. Each fills a {@code <table>_new} copy (or a
 * stg_ working table) from db_iemr / db_identity; the job then swaps the copies in. Every rule here
 * mirrors a live query, named in the comments, so db_reporting counts equal the live counts.
 */
final class ReportingEtlSql {

    /** Tables rebuilt as {@code <name>_new} and swapped in. Order matters only for the RENAME. */
    static final List<String> SWAPPED = List.of(
            "tbmja_dim_village_up", "tbmja_dim_geo_level", "tbmja_fact_ben_map", "tbmja_fact_addr_owner", "tbmja_fact_tb_screen", "tbmja_fact_ben",
            "tbmja_fact_ben_household", "tbmja_agg_camp_day", "tbmja_dim_vanset", "tbmja_agg_reg_day", "tbmja_agg_screen_day",
            "tbmja_agg_screened_village", "tbmja_fact_van_sync", "tbmja_fact_ben_tb", "tbmja_agg_matrix_day", "tbmja_agg_unscreened",
            "tbmja_agg_analysis");


    /**
     * The tables of db_reporting this job reads and writes, created by AMRIT-DB migration
     * dbreporting/V5__TBMJA_Dashboard_Reporting_Tables.sql (change a table there, in a new migration).
     * Besides them the job creates, by itself, the master copies (tbmja_src_*) and the per-person
     * profile tables (ReportingProfileSql), whose columns follow their source tables.
     */
    static List<String> migrated() {
        List<String> out = new ArrayList<>(SWAPPED);
        out.addAll(STAGING);
        out.add("tbmja_etl_run_log");
        out.add("tbmja_etl_table_state");
        return out;
    }

    /**
     * A db_iemr ({@code identity} false) or db_identity table that the APIs read, copied whole each night to
     * db_reporting as {@code tbmja_src_<table>} with the source's columns and keys, less {@code drop} (secrets
     * and biometrics the APIs never show), plus {@code keys}. The APIs read only db_reporting: the query layer
     * points {@code db_iemr.<table>} / {@code db_identity.<table>} at the copy (NativeQueryRepository).
     */
    record Mirror(boolean identity, String table, List<String> drop, List<String> keys) {
        String name() {
            return "tbmja_src_" + table;
        }
    }

    static final List<Mirror> MIRRORS = List.of(
            new Mirror(false, "m_district", List.of(), List.of()),
            new Mirror(false, "m_facility", List.of(), List.of()),
            new Mirror(false, "m_nikshay_device_configuration", List.of(), List.of()),
            new Mirror(false, "m_nikshay_device_village_mapping", List.of(), List.of()),
            new Mirror(false, "m_nikshay_district", List.of(), List.of()),
            new Mirror(false, "m_nikshay_facility", List.of(), List.of()),
            new Mirror(false, "m_nikshay_state", List.of(), List.of()),
            new Mirror(false, "m_nikshay_tu", List.of(), List.of()),
            new Mirror(false, "m_nikshay_village", List.of(), List.of()),
            new Mirror(false, "m_providerservicemapping", List.of(), List.of()),
            new Mirror(false, "m_role", List.of(), List.of()),
            new Mirror(false, "m_state", List.of(), List.of()),
            new Mirror(false, "m_user", List.of("Password", "AgentPassword", "CZPassword", "dhistoken", "AadhaarNo", "PAN", "failed_attempt", "lock_timestamp"), List.of()),
            new Mirror(false, "m_userservicerolemapping", List.of(), List.of()),
            new Mirror(false, "m_van", List.of(), List.of()));

    /** Every table swapped at the end of a run: the built ones and the copies. */
    static List<String> swapped() {
        List<String> out = new ArrayList<>(SWAPPED);
        out.addAll(ReportingProfileSql.NAMES);
        for (Mirror m : MIRRORS) out.add(m.name());
        return out;
    }

    /**
     * Fresh {@code _new} copy of a source table ({@code src} = schema.table): same columns and keys (made LIKE the
     * source, so it follows source changes), less the dropped columns it has ({@code dropPresent}). The live copy is
     * created empty on the first run, for the swap.
     */
    static List<String> mirrorPrepare(String R, Mirror m, String src, List<String> dropPresent) {
        String t = R + "." + m.name();
        List<String> out = new ArrayList<>();
        out.add("DROP TABLE IF EXISTS " + t + "_old");
        out.add("DROP TABLE IF EXISTS " + t + "_new");
        out.add("CREATE TABLE IF NOT EXISTS " + t + " LIKE " + src);
        out.add("CREATE TABLE " + t + "_new LIKE " + src);
        if (!dropPresent.isEmpty()) {
            out.add("ALTER TABLE " + t + "_new " + String.join(", ", dropPresent.stream().map(c -> "DROP COLUMN `" + c + "`").toList()));
        }
        return out;
    }

    /** Fills the copy ({@code columns}: the source's, less the dropped ones), then adds its extra keys. */
    static List<Step> mirrorSteps(String R, Mirror m, String src, List<String> columns) {
        String cols = String.join(", ", columns.stream().map(c -> "`" + c + "`").toList());
        List<Step> out = new ArrayList<>();
        out.add(new Step(m.name(), "INSERT INTO " + R + "." + m.name() + "_new (" + cols + ")\nSELECT " + cols + " FROM " + src));
        if (!m.keys().isEmpty()) {
            out.add(new Step(m.name() + ".keys", "ALTER TABLE " + R + "." + m.name() + "_new ADD " + String.join(", ADD ", m.keys())));
        }
        return out;
    }

    /** Working tables, emptied before and after each run. */
    static final List<String> STAGING = List.of(
            "tbmja_stg_addr_van", "tbmja_stg_det_reg", "tbmja_stg_det_van", "tbmja_stg_ben_id", "tbmja_stg_reached", "tbmja_stg_pregnant",
            "tbmja_stg_suspected", "tbmja_stg_treated", "tbmja_stg_vanset_addr", "tbmja_stg_vanset_id", "tbmja_stg_ben_agg",
            "tbmja_stg_screen_day", "tbmja_stg_matrix_day", "tbmja_stg_gap");

    record Step(String name, String sql) { }

    private ReportingEtlSql() { }

    /**
     * Age band of a birth date on a day, the matrix's buckets (TbScreeningService.matrixBucketSql): 0 under 1,
     * 1 1-5, 2 6-15, 3 16-30, 4 31-60, 5 over 60, 9 no birth date. The analysis' 0-15 is bands 0 to 2.
     */
    /**
     * tbmja_agg_analysis's rows: people with a live screening row per registration day, sex, age band (on their
     * registration date, as every dashboard age) and flags. With {@code campDays} each person once per camp day (ReportingProfileSql.campEvents).
     */
    static String analysisSelect(String R, boolean campDays) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.day, g.sex,\n"
                + "       " + ageBand("m.dob", "COALESCE(m.created_date, CURDATE())") + " age_band,\n"
                + "       g.pos, IFNULL(b.a_tn, 0) a_tn, IFNULL(b.a_cxr, 0) a_cxr, sc.sp sym_p, sc.sn sym_n,\n"
                + (campDays ? "       ce.camp_van, ce.camp_day, ce.camp_prev, COALESCE(ce.camp_first, 1) camp_first,\n" : "")
                + "       COUNT(*) people\n"
                + "FROM (SELECT ben_reg_id, MIN(visit_date) fv, MAX(sym_present) sp, MAX(sym_no) sn\n"
                + "      FROM " + R + ".tbmja_fact_tb_screen_new WHERE del0 = 1 GROUP BY ben_reg_id) sc\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = sc.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = sc.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = sc.ben_reg_id\n"
                + (campDays ? "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = sc.ben_reg_id\n" : "")
                + "GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14" + (campDays ? ", 15, 16, 17, 18" : "");
    }

    static String ageBand(String dob, String at) {
        return Reporting.ageBand(dob, at);
    }

    /** " AND <col> IN (ids)" for a geography level (0 state, 1 district, 2 TU), "" with no programme limit. */
    private static String scope(com.iemr.tbmja.service.ProgramGeography program, int depth) {
        String c = program.levelCond(depth, "n.NikshayStateID", "d.NikshayDistrictID", "t.NikshayTUID");
        return c == null ? "" : " AND " + c;
    }

    /** True (1) when a text column holds a value: not NULL and not blank. */
    static String filled(String col) {
        return "(" + col + " IS NOT NULL AND TRIM(" + col + ") != '')";
    }

    /** True (1) when an X-ray result is abnormal ({@link Reporting#abnormalCxr}). */
    static String abnormalCxr(String col) {
        return Reporting.abnormalCxr(col);
    }

    private static String alive(String a) {
        return "(" + a + ".Deleted = 0 OR " + a + ".Deleted IS NULL)";
    }

    /**
     * @param I db_iemr schema, @param D db_identity schema, @param R db_reporting schema
     */
    static List<Step> build(String I, String D, String R) {
        return build(I, D, R, com.iemr.tbmja.service.ProgramGeography.all());
    }

    /** As above, with the programme geography for tbmja_dim_geo_level. */
    static List<Step> build(String I, String D, String R, com.iemr.tbmja.service.ProgramGeography program) {
        List<Step> s = new ArrayList<>();

        // ---- identity join keys (IdentityKeys.address / details), computed once instead of per row
        s.add(new Step("tbmja_stg_addr_van", "INSERT INTO " + R + ".tbmja_stg_addr_van (van_serial, van_id, address_id)\n"
                + "SELECT ka.VanSerialNo, ka.VanID, MAX(ka.BenAddressID)\n"
                + "FROM " + D + ".i_beneficiaryaddress ka\n"
                + "WHERE ka.Deleted = 0 AND ka.VanSerialNo IS NOT NULL AND ka.VanID IS NOT NULL\n"
                + "GROUP BY ka.VanSerialNo, ka.VanID"));
        s.add(new Step("tbmja_stg_det_reg", "INSERT INTO " + R + ".tbmja_stg_det_reg (ben_reg_id, details_id)\n"
                + "SELECT kd.BeneficiaryRegID, MAX(kd.BeneficiaryDetailsId)\n"
                + "FROM " + D + ".i_beneficiarydetails kd\n"
                + "WHERE kd.Deleted = 0 AND kd.BeneficiaryRegID IS NOT NULL\n"
                + "GROUP BY kd.BeneficiaryRegID"));
        s.add(new Step("tbmja_stg_det_van", "INSERT INTO " + R + ".tbmja_stg_det_van (van_serial, van_id, details_id)\n"
                + "SELECT kv.VanSerialNo, kv.VanID, MAX(kv.BeneficiaryDetailsId)\n"
                + "FROM " + D + ".i_beneficiarydetails kv\n"
                + "WHERE kv.Deleted = 0 AND kv.BeneficiaryRegID IS NULL AND kv.VanSerialNo IS NOT NULL AND kv.VanID IS NOT NULL\n"
                + "GROUP BY kv.VanSerialNo, kv.VanID"));

        // ---- geography for the person filters (GeoService.villageIdCond)
        // Only the villages that matter: a live address's permanent village (every person keeps their
        // place, so the counts equal the live queries) plus the camp villages. Not all ~3.8 million
        // Nikshay villages: tbmja_fact_ben_map is the only reader and joins on the address village.
        s.add(new Step("tbmja_dim_village_up", "INSERT INTO " + R + ".tbmja_dim_village_up_new (village_id, facility_id, tu_id, district_id, state_id)\n"
                + "SELECT v.NikshayVillageID,\n"
                + "       MIN(v.NikshayFacilityID),\n"
                + "       MIN(CASE WHEN " + alive("f") + " THEN f.NikshayTUID END),\n"
                + "       MIN(CASE WHEN " + alive("f") + " AND " + alive("t") + " THEN t.NikshayDistrictID END),\n"
                + "       MIN(CASE WHEN " + alive("f") + " AND " + alive("t") + " AND " + alive("d") + " THEN d.NikshayStateID END)\n"
                + "FROM (SELECT ad.PermVillageId vid FROM " + D + ".i_beneficiaryaddress ad\n"
                + "      WHERE ad.Deleted = 0 AND ad.PermVillageId IS NOT NULL\n"
                + "      UNION\n"
                + "      SELECT bf.villageID FROM " + I + ".i_ben_flow_outreach bf\n"
                + "      WHERE bf.villageID IS NOT NULL) k\n"
                + "JOIN " + I + ".m_nikshay_village v ON v.NikshayVillageID = k.vid\n"
                + "LEFT JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID\n"
                + "LEFT JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID\n"
                + "LEFT JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID\n"
                + "WHERE " + alive("v") + " AND v.NikshayVillageID IS NOT NULL\n"
                + "GROUP BY v.NikshayVillageID"));

        // ---- programme geography per level (CoverageService.baseSql, ProgramGeography): the listed states,
        // districts and TUs, and every live PHI and village under a listed TU; all parents live.
        String n = I + ".m_nikshay_state n";
        String jd = "JOIN " + I + ".m_nikshay_district d ON d.NikshayStateID = n.NikshayStateID";
        String jt = "JOIN " + I + ".m_nikshay_tu t ON t.NikshayDistrictID = d.NikshayDistrictID";
        String jf = "JOIN " + I + ".m_nikshay_facility f ON f.NikshayTUID = t.NikshayTUID";
        String jv = "JOIN " + I + ".m_nikshay_village v ON v.NikshayFacilityID = f.NikshayFacilityID";
        String into = "INSERT INTO " + R + ".tbmja_dim_geo_level_new (level, state_id, district_id, tu_id, facility_id, village_id)\n";
        String sIn = scope(program, 0), dIn = scope(program, 1), tIn = scope(program, 2);
        s.add(new Step("tbmja_dim_geo_level.state", into
                + "SELECT 0, n.NikshayStateID, NULL, NULL, NULL, NULL FROM " + n + "\nWHERE " + alive("n") + sIn));
        s.add(new Step("tbmja_dim_geo_level.district", into
                + "SELECT 1, n.NikshayStateID, d.NikshayDistrictID, NULL, NULL, NULL FROM " + n + "\n" + jd
                + "\nWHERE " + alive("n") + " AND " + alive("d") + dIn));
        s.add(new Step("tbmja_dim_geo_level.tu", into
                + "SELECT 2, n.NikshayStateID, d.NikshayDistrictID, t.NikshayTUID, NULL, NULL FROM " + n + "\n" + jd + "\n" + jt
                + "\nWHERE " + alive("n") + " AND " + alive("d") + " AND " + alive("t") + tIn));
        s.add(new Step("tbmja_dim_geo_level.facility", into
                + "SELECT 3, n.NikshayStateID, d.NikshayDistrictID, t.NikshayTUID, f.NikshayFacilityID, NULL FROM " + n + "\n"
                + jd + "\n" + jt + "\n" + jf
                + "\nWHERE " + alive("n") + " AND " + alive("d") + " AND " + alive("t") + " AND " + alive("f") + tIn));
        s.add(new Step("tbmja_dim_geo_level.village", into
                + "SELECT 4, n.NikshayStateID, d.NikshayDistrictID, t.NikshayTUID, f.NikshayFacilityID, v.NikshayVillageID FROM " + n + "\n"
                + jd + "\n" + jt + "\n" + jf + "\n" + jv
                + "\nWHERE " + alive("n") + " AND " + alive("d") + " AND " + alive("t") + " AND " + alive("f") + " AND " + alive("v") + tIn));

        // ---- people: live mapping -> its own live address (+ details), geography resolved
        s.add(new Step("tbmja_fact_ben_map", "INSERT INTO " + R + ".tbmja_fact_ben_map_new\n"
                + "  (ben_reg_id, created_date, van_id, address_id, village_id, is_assam,\n"
                + "   facility_id, tu_id, district_id, state_id, gender, dob,\n"
                + "   perm_state, perm_district, perm_sub_district, perm_village, team_van_id, team_name, details_id, sort_date,\n"
                + "   first_name, middle_name, last_name, details_reg_id, ben_account_id, is_death, religion, community,\n"
                + "   occupation, education, literacy_status, marital_status, nikshay_id, perm_pin_code, preferred_phone)\n"
                + "SELECT mp.BenRegId, mp.CreatedDate, mp.VanID, ad.BenAddressID, ad.PermVillageId,\n"
                + "       COALESCE(ad.PermState LIKE '%assam%', 0),\n"
                + "       g.facility_id, g.tu_id, g.district_id, g.state_id, d.Gender, d.DOB,\n"
                + "       ad.PermState, ad.PermDistrict, ad.PermSubDistrict, ad.PermVillage, v.VanID, v.VanName,\n"
                + "       d.BeneficiaryDetailsId, COALESCE(d.CreatedDate, mp.CreatedDate),\n"
                + "       d.FirstName, d.MiddleName, d.LastName, d.BeneficiaryRegID, mp.BenAccountID, d.is_death, d.religion,\n"
                + "       d.community, d.occupation, d.education, d.LiteracyStatus, d.MaritalStatus, d.nikshayId,\n"
                + "       ad.PermPinCode, ct.PreferredPhoneNum\n"
                + "FROM " + D + ".i_beneficiarymapping mp\n"
                + "LEFT JOIN " + R + ".tbmja_stg_addr_van av ON av.van_serial = mp.BenAddressID AND av.van_id = mp.VanID\n"
                + "JOIN " + D + ".i_beneficiaryaddress ad\n"
                + "  ON ad.BenAddressID = COALESCE(av.address_id, mp.BenAddressID) AND ad.Deleted = 0\n"
                + "LEFT JOIN " + R + ".tbmja_dim_village_up_new g ON g.village_id = ad.PermVillageId\n"
                + "LEFT JOIN " + R + ".tbmja_stg_det_reg dr ON dr.ben_reg_id = mp.BenRegId\n"
                + "LEFT JOIN " + R + ".tbmja_stg_det_van dv ON dv.van_serial = mp.BenDetailsId AND dv.van_id = mp.VanID\n"
                + "LEFT JOIN " + D + ".i_beneficiarydetails d\n"
                + "  ON d.BeneficiaryDetailsId = COALESCE(dr.details_id, dv.details_id, mp.BenDetailsId) AND d.Deleted = 0\n"
                + "LEFT JOIN " + I + ".m_van v ON v.VanID = mp.VanID\n"
                + "LEFT JOIN " + D + ".i_beneficiarycontacts ct ON ct.BenContactsID = mp.BenContactsId\n"
                + "WHERE mp.Deleted = 0 AND mp.BenRegId IS NOT NULL\n"
                // ids follow BenMapId, so the highest id of a person is their newest mapping
                + "ORDER BY mp.BenMapId"));
        // One row per person: a person with several live mappings keeps the newest (highest BenMapId) that has a
        // live address, as DashboardRepo reads a person. The list pages, its total and every rollup then count
        // the person once, in one area.
        s.add(new Step("tbmja_fact_ben_map.dedupe", "DELETE m FROM " + R + ".tbmja_fact_ben_map_new m\n"
                + "JOIN (\n"
                + "  SELECT id FROM (\n"
                + "    SELECT id, ROW_NUMBER() OVER (PARTITION BY ben_reg_id ORDER BY id DESC) rn\n"
                + "    FROM " + R + ".tbmja_fact_ben_map_new\n"
                + "  ) r WHERE r.rn > 1\n"
                + ") d ON d.id = m.id"));

        // ---- households (TbScreeningService.householdBreakdown: live rmnch rows with a houseoldId)
        s.add(new Step("tbmja_fact_ben_household", "INSERT IGNORE INTO " + R + ".tbmja_fact_ben_household_new (ben_reg_id, household_id)\n"
                + "SELECT DISTINCT rm.BeneficiaryRegID, rm.houseoldId\n"
                + "FROM " + D + ".i_beneficiarydetails_rmnch rm\n"
                + "WHERE (rm.Deleted = 0 OR rm.Deleted IS NULL) AND rm.BeneficiaryRegID IS NOT NULL\n"
                + "  AND rm.houseoldId IS NOT NULL AND TRIM(CAST(rm.houseoldId AS CHAR)) != ''"));

        // ---- address owners (IdentityKeys.ownerExists): van copies, else the central id
        s.add(new Step("tbmja_fact_addr_owner.van", "INSERT INTO " + R + ".tbmja_fact_addr_owner_new (address_id, van_id, created_date)\n"
                + "SELECT ka.BenAddressID, m2.VanID, m2.CreatedDate\n"
                + "FROM " + D + ".i_beneficiarymapping m2\n"
                + "JOIN " + D + ".i_beneficiaryaddress ka\n"
                + "  ON ka.VanSerialNo = m2.BenAddressID AND ka.VanID = m2.VanID AND ka.Deleted = 0\n"
                + "WHERE m2.Deleted = 0 AND m2.VanID IS NOT NULL"));
        s.add(new Step("tbmja_fact_addr_owner.central", "INSERT INTO " + R + ".tbmja_fact_addr_owner_new (address_id, van_id, created_date)\n"
                + "SELECT m2.BenAddressID, m2.VanID, m2.CreatedDate\n"
                + "FROM " + D + ".i_beneficiarymapping m2\n"
                + "LEFT JOIN " + R + ".tbmja_stg_addr_van av ON av.van_serial = m2.BenAddressID AND av.van_id = m2.VanID\n"
                + "WHERE m2.Deleted = 0 AND m2.VanID IS NOT NULL AND m2.BenAddressID IS NOT NULL AND av.address_id IS NULL"));

        // ---- TB screening rows (TbIndicatorService, analysis slice, unscreened)
        s.add(new Step("tbmja_fact_tb_screen", "INSERT INTO " + R + ".tbmja_fact_tb_screen_new\n"
                + "  (ben_reg_id, visit_date, del0, sym_yes, asym_yes, hist, sym_present, sym_no, cxr_ref, tn_ref)\n"
                + "SELECT sr.ben_reg_id, sr.visit_date,\n"
                + "       COALESCE(sr.deleted = 0, 0),\n"
                + "       COALESCE(sr.sympotomatic = 'Yes', 0),\n"
                + "       COALESCE(sr.asymptomatic = 'Yes', 0),\n"
                + "       COALESCE(sr.history_check = 1, 0),\n"
                + "       CASE WHEN sr.sympotomatic IS NOT NULL AND sr.sympotomatic != ''\n"
                + "             AND LOWER(sr.sympotomatic) NOT IN ('no','n','0') THEN 1 ELSE 0 END,\n"
                + "       CASE WHEN LOWER(IFNULL(sr.sympotomatic,'')) IN ('no','n','0') THEN 1 ELSE 0 END,\n"
                + "       COALESCE(sr.referred_for_digital_chest_xray = 1, 0),\n"
                + "       COALESCE(sr.referred_for_sputum_collection = 1, 0)\n"
                + "FROM " + I + ".tb_screening sr\n"
                + "WHERE (sr.deleted = 0 OR sr.deleted IS NULL) AND sr.ben_reg_id IS NOT NULL"));

        // ---- per person flags
        s.add(new Step("tbmja_stg_reached.screening", "INSERT IGNORE INTO " + R + ".tbmja_stg_reached (ben_reg_id)\n"
                + "SELECT DISTINCT ben_reg_id FROM " + I + ".tb_screening\n"
                + "WHERE deleted = 0 AND ben_reg_id IS NOT NULL"));
        s.add(new Step("tbmja_stg_reached.visit", "INSERT IGNORE INTO " + R + ".tbmja_stg_reached (ben_reg_id)\n"
                + "SELECT DISTINCT BeneficiaryRegID FROM " + I + ".t_benvisitdetail\n"
                + "WHERE (Deleted = 0 OR Deleted IS NULL) AND BeneficiaryRegID IS NOT NULL\n"
                + "  AND LOWER(IFNULL(VisitCategory,'')) LIKE '%stop%tb%'"));
        s.add(new Step("tbmja_stg_pregnant.register", "INSERT IGNORE INTO " + R + ".tbmja_stg_pregnant (ben_reg_id)\n"
                // the register's ben_id is the AMRIT BeneficiaryID, not the BenRegId
                + "SELECT DISTINCT rm.BenRegId FROM " + I + ".t_pregnant_woman_register p\n"
                + "JOIN " + D + ".m_beneficiaryregidmapping rm ON rm.BeneficiaryID = p.ben_id\n"
                + "WHERE p.is_active = 1"));
        s.add(new Step("tbmja_stg_pregnant.rmnch", "INSERT IGNORE INTO " + R + ".tbmja_stg_pregnant (ben_reg_id)\n"
                + "SELECT DISTINCT r.BeneficiaryRegID FROM " + D + ".i_beneficiarydetails_rmnch r\n"
                + "WHERE r.reproductiveStatusId = 1 AND r.BeneficiaryRegID IS NOT NULL"));
        s.add(new Step("tbmja_stg_pregnant.visit", "INSERT IGNORE INTO " + R + ".tbmja_stg_pregnant (ben_reg_id)\n"
                + "SELECT DISTINCT v.BeneficiaryRegID FROM " + I + ".t_benvisitdetail v\n"
                + "WHERE (v.Deleted = 0 OR v.Deleted IS NULL) AND v.BeneficiaryRegID IS NOT NULL\n"
                + "  AND (LOWER(TRIM(IFNULL(v.PregnancyStatus,''))) IN ('yes','y','pregnant','positive','1')\n"
                + "       OR LOWER(IFNULL(v.PregnancyStatus,'')) LIKE '%pregnan%')"));
        s.add(new Step("tbmja_stg_suspected", "INSERT INTO " + R + ".tbmja_stg_suspected\n"
                + "  (ben_reg_id, cxr, xpres, tested, pos, rif, drtb, a_cxr, a_tn)\n"
                + "SELECT sp.benRegID,\n"
                + "       COALESCE(MAX(sp.chest_xray_result IS NOT NULL), 0),\n"
                + "       COALESCE(MAX(sp.chest_xray_result IN ('TB Presumptive', 'Positive')), 0),\n"
                + "       COALESCE(MAX(sp.sputum_test_result IS NOT NULL), 0),\n"
                + "       COALESCE(MAX(sp.sputum_test_result = 'TB Positive'), 0),\n"
                + "       COALESCE(MAX(sp.sputum_test_result = 'TB Positive' AND sp.mdr_rif_result IS NOT NULL), 0),\n"
                + "       COALESCE(MAX(sp.is_drtb_confirmed = 1), 0),\n"
                + "       MAX(CASE WHEN sp.is_chest_xray_done = 1 THEN 1 ELSE 0 END),\n"
                + "       MAX(CASE WHEN sp.sputum_test_result IS NOT NULL AND TRIM(sp.sputum_test_result) != '' THEN 1 ELSE 0 END)\n"
                + "FROM " + I + ".tb_suspected sp\n"
                + "WHERE sp.benRegID IS NOT NULL\n"
                + "GROUP BY sp.benRegID"));
        s.add(new Step("tbmja_stg_treated", "INSERT INTO " + R + ".tbmja_stg_treated (ben_reg_id, tx)\n"
                + "SELECT cs.benRegID, COALESCE(MAX(cs.treatment_start_date IS NOT NULL), 0)\n"
                + "FROM " + I + ".tb_confirmed_cases cs\n"
                + "WHERE cs.benRegID IS NOT NULL\n"
                + "GROUP BY cs.benRegID"));
        s.add(new Step("tbmja_stg_ben_id.map", "INSERT IGNORE INTO " + R + ".tbmja_stg_ben_id (ben_reg_id)\n"
                + "SELECT DISTINCT ben_reg_id FROM " + R + ".tbmja_fact_ben_map_new"));
        s.add(new Step("tbmja_stg_ben_id.screen", "INSERT IGNORE INTO " + R + ".tbmja_stg_ben_id (ben_reg_id)\n"
                + "SELECT DISTINCT ben_reg_id FROM " + R + ".tbmja_fact_tb_screen_new"));
        // follow-up flags: any row of the person, in any of the three tables, that records the step
        String gap = "INSERT INTO " + R + ".tbmja_stg_gap (ben_reg_id, sput, naat, cxrd)\n";
        String gapMerge = "ON DUPLICATE KEY UPDATE sput = GREATEST(tbmja_stg_gap.sput, n.sput),\n"
                + "  naat = GREATEST(tbmja_stg_gap.naat, n.naat), cxrd = GREATEST(tbmja_stg_gap.cxrd, n.cxrd)";
        s.add(new Step("tbmja_stg_gap.suspected", "INSERT INTO " + R + ".tbmja_stg_gap (ben_reg_id, sput, naat, cxrd, xabn, sputc)\n"
                + "SELECT * FROM (SELECT sp.benRegID ben,\n"
                + "  COALESCE(MAX(sp.is_sputum_collected = 1 OR " + filled("sp.sputum_test_result") + "), 0) sput,\n"
                + "  COALESCE(MAX(" + filled("sp.sputum_test_result") + "), 0) naat,\n"
                + "  COALESCE(MAX(sp.is_chest_xray_done = 1 OR " + filled("sp.chest_xray_result") + "), 0) cxrd,\n"
                + "  COALESCE(MAX(" + abnormalCxr("sp.chest_xray_result") + "), 0) xabn,\n"
                + "  COALESCE(MAX(sp.is_sputum_collected = 1), 0) sputc\n"
                + "  FROM " + I + ".tb_suspected sp WHERE sp.benRegID IS NOT NULL GROUP BY sp.benRegID) n\n"
                + gapMerge));
        s.add(new Step("tbmja_stg_gap.diagnostics", gap
                + "SELECT * FROM (SELECT t.ben_reg_id ben,\n"
                + "  COALESCE(MAX(t.sputum_submitted_at IS NOT NULL OR t.SputumCollectionDate IS NOT NULL OR " + filled("t.truenat_result") + "), 0) sput,\n"
                + "  COALESCE(MAX(" + filled("t.truenat_result") + "), 0) naat,\n"
                + "  COALESCE(MAX(t.is_digital_chest_xray_conducted = 1 OR " + filled("t.digital_chest_xray_result") + "), 0) cxrd\n"
                + "  FROM " + I + ".tb_stoptb_diagnostics t WHERE t.deleted = 0 AND t.ben_reg_id IS NOT NULL GROUP BY t.ben_reg_id) n\n"
                + gapMerge));
        s.add(new Step("tbmja_stg_gap.screening", gap
                + "SELECT * FROM (SELECT t.ben_reg_id ben, 1 sput, 0 naat, 0 cxrd\n"
                + "  FROM " + I + ".tb_screening t WHERE t.deleted = 0 AND t.ben_reg_id IS NOT NULL\n"
                + "    AND t.sputum_sample_submitted_at IS NOT NULL GROUP BY t.ben_reg_id) n\n"
                + gapMerge));
        s.add(new Step("tbmja_fact_ben", "INSERT INTO " + R + ".tbmja_fact_ben_new\n"
                + "  (ben_reg_id, reached, pregnant, cxr, xpres, tested, pos, rif, drtb, tx, a_cxr, a_tn, sput, naat, cxrd, xabn, sputc)\n"
                + "SELECT b.ben_reg_id,\n"
                + "       r.ben_reg_id IS NOT NULL, p.ben_reg_id IS NOT NULL,\n"
                + "       COALESCE(s.cxr, 0), COALESCE(s.xpres, 0), COALESCE(s.tested, 0), COALESCE(s.pos, 0),\n"
                + "       COALESCE(s.rif, 0), COALESCE(s.drtb, 0), COALESCE(c.tx, 0), COALESCE(s.a_cxr, 0), COALESCE(s.a_tn, 0),\n"
                + "       COALESCE(gp.sput, 0), COALESCE(gp.naat, 0), COALESCE(gp.cxrd, 0), COALESCE(gp.xabn, 0), COALESCE(gp.sputc, 0)\n"
                + "FROM " + R + ".tbmja_stg_ben_id b\n"
                + "LEFT JOIN " + R + ".tbmja_stg_reached r ON r.ben_reg_id = b.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_stg_pregnant p ON p.ben_reg_id = b.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_stg_suspected s ON s.ben_reg_id = b.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_stg_treated c ON c.ben_reg_id = b.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_stg_gap gp ON gp.ben_reg_id = b.ben_reg_id"));

        // ---- camps (CampService.campSql), pre-computed at the lowest level: one row per van + village + visit
        // day + the person's previous visit day at that camp, with how many people. A camp's people over any
        // date range [from, to] is then an exact SUM: each person is counted once, on their first day in the
        // range, i.e. the row whose day is in the range and whose prev_day is before from (or none).
        // Visits without a person still mark the day (people 0); a visit with no date at all (none today) counts
        // no one. Village chain resolved here, all parents live; camps are not limited to the programme geography.
        s.add(new Step("tbmja_agg_camp_day", "INSERT INTO " + R + ".tbmja_agg_camp_day_new\n"
                + "  (van_id, state_id, district_id, tu_id, facility_id, village_id, day, prev_day, people, synced_at)\n"
                + "SELECT y.van, y.state, y.district, y.tu, y.facility, y.village, y.day, y.prev_day,\n"
                + "       SUM(y.ben IS NOT NULL AND y.day IS NOT NULL), MAX(y.synced)\n"
                + "FROM (\n"
                + "  SELECT x.*, CASE WHEN x.ben IS NULL OR x.day IS NULL THEN NULL ELSE\n"
                + "           LAG(x.day) OVER (PARTITION BY x.van, x.village, x.ben, x.day IS NULL ORDER BY x.day) END prev_day\n"
                + "  FROM (\n"
                + "    SELECT bf.vanID van, d.NikshayStateID state, t.NikshayDistrictID district, f.NikshayTUID tu,\n"
                + "           v.NikshayFacilityID facility, v.NikshayVillageID village, bf.beneficiary_reg_id ben,\n"
                + "           DATE(COALESCE(bf.visitDate, bf.registrationDate, bf.created_date)) day, MAX(bf.SyncedDate) synced\n"
                + "    FROM " + I + ".i_ben_flow_outreach bf\n"
                + "    JOIN " + I + ".m_nikshay_village v ON v.NikshayVillageID = bf.villageID\n"
                + "    JOIN " + I + ".m_nikshay_facility f ON f.NikshayFacilityID = v.NikshayFacilityID\n"
                + "    JOIN " + I + ".m_nikshay_tu t ON t.NikshayTUID = f.NikshayTUID\n"
                + "    JOIN " + I + ".m_nikshay_district d ON d.NikshayDistrictID = t.NikshayDistrictID\n"
                + "    WHERE (bf.deleted = 0 OR bf.deleted IS NULL) AND bf.vanID IS NOT NULL\n"
                + "      AND " + alive("v") + " AND " + alive("f") + " AND " + alive("t") + " AND " + alive("d") + "\n"
                + "    GROUP BY bf.vanID, d.NikshayStateID, t.NikshayDistrictID, f.NikshayTUID, v.NikshayFacilityID,\n"
                + "             v.NikshayVillageID, bf.beneficiary_reg_id, day\n"
                + "  ) x\n"
                + ") y\n"
                + "GROUP BY y.van, y.state, y.district, y.tu, y.facility, y.village, y.day, y.prev_day"));

        // ---- counts pre-computed at the lowest level, so the dashboard sums rows instead of counting people.
        // Who counts is exactly Reporting.mapWhere's: one row per person (tbmja_fact_ben_map), Assam left out,
        // area by the resolved ids, team by the person's address-owner vans (a "van set" id; tbmja_dim_vanset
        // lists its vans, 0 = no owner). Camp-window limits are not pre-computed: those requests keep the
        // per-person query. tbmja_fact_ben_map holds one row per person (step tbmja_fact_ben_map.dedupe), so each
        // person adds 1 to exactly one group; tbmja_stg_ben_agg is keyed by ben_reg_id.
        s.add(new Step("tbmja_stg_vanset_addr", "INSERT INTO " + R + ".tbmja_stg_vanset_addr (address_id, vans_hash)\n"
                + "SELECT o.address_id, SHA2(GROUP_CONCAT(DISTINCT o.van_id ORDER BY o.van_id SEPARATOR ','), 256)\n"
                + "FROM " + R + ".tbmja_fact_addr_owner_new o\n"
                + "GROUP BY o.address_id"));
        s.add(new Step("tbmja_stg_vanset_id", "INSERT IGNORE INTO " + R + ".tbmja_stg_vanset_id (vans_hash)\n"
                + "SELECT DISTINCT a.vans_hash FROM " + R + ".tbmja_stg_vanset_addr a ORDER BY a.vans_hash"));
        s.add(new Step("tbmja_dim_vanset", "INSERT INTO " + R + ".tbmja_dim_vanset_new (vanset_id, van_id)\n"
                + "SELECT DISTINCT k.vanset_id, o.van_id\n"
                + "FROM " + R + ".tbmja_stg_vanset_addr a\n"
                + "JOIN " + R + ".tbmja_stg_vanset_id k ON k.vans_hash = a.vans_hash\n"
                + "JOIN " + R + ".tbmja_fact_addr_owner_new o ON o.address_id = a.address_id"));
        s.add(new Step("tbmja_stg_ben_agg", "INSERT INTO " + R + ".tbmja_stg_ben_agg\n"
                + "  (ben_reg_id, state_id, district_id, tu_id, facility_id, village_id, vanset_id, day,\n"
                + "   perm_state, perm_district, perm_sub_district, team_van_id, team_name, sex,\n"
                + "   reached, cxr, xpres, tested, pos, rif, drtb, tx, sput, naat, cxrd)\n"
                + "SELECT m.ben_reg_id, m.state_id, m.district_id, m.tu_id, m.facility_id, m.village_id, COALESCE(k.vanset_id, 0),\n"
                + "       DATE(m.created_date), m.perm_state, m.perm_district, m.perm_sub_district, m.team_van_id, m.team_name,\n"
                + "       CASE WHEN UPPER(IFNULL(m.gender, '')) LIKE 'M%' THEN 'M' WHEN UPPER(IFNULL(m.gender, '')) LIKE 'F%' THEN 'F'\n"
                + "            WHEN UPPER(IFNULL(m.gender, '')) LIKE 'T%' THEN 'T' ELSE 'U' END,\n"
                + "       COALESCE(b.reached, 0), COALESCE(b.cxr, 0), COALESCE(b.xpres, 0), COALESCE(b.tested, 0),\n"
                + "       COALESCE(b.pos, 0), COALESCE(b.rif, 0), COALESCE(b.drtb, 0), COALESCE(b.tx, 0),\n"
                + "       COALESCE(b.sput, 0), COALESCE(b.naat, 0), COALESCE(b.cxrd, 0)\n"
                + "FROM " + R + ".tbmja_fact_ben_map_new m\n"
                + "LEFT JOIN " + R + ".tbmja_stg_vanset_addr a ON a.address_id = m.address_id\n"
                + "LEFT JOIN " + R + ".tbmja_stg_vanset_id k ON k.vans_hash = a.vans_hash\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = m.ben_reg_id\n"
                + "WHERE m.is_assam = 0"));
        s.add(new Step("tbmja_agg_reg_day", "INSERT INTO " + R + ".tbmja_agg_reg_day_new\n"
                + "  (state_id, district_id, tu_id, facility_id, village_id, vanset_id, day,\n"
                + "   perm_state, perm_district, perm_sub_district, team_van_id, team_name, sex, reached, people)\n"
                + "SELECT state_id, district_id, tu_id, facility_id, village_id, vanset_id, day,\n"
                + "       perm_state, perm_district, perm_sub_district, team_van_id, team_name, sex, reached, COUNT(*)\n"
                + "FROM " + R + ".tbmja_stg_ben_agg\n"
                + "GROUP BY state_id, district_id, tu_id, facility_id, village_id, vanset_id, day,\n"
                + "         perm_state, perm_district, perm_sub_district, team_van_id, team_name, sex, reached"));
        // one row per person and screening day (TbIndicatorService.reportingSql: any screening row, the day's flags)
        s.add(new Step("tbmja_stg_screen_day", "INSERT INTO " + R + ".tbmja_stg_screen_day (ben_reg_id, day, sym, asym, hist)\n"
                + "SELECT sc.ben_reg_id, DATE(sc.visit_date), MAX(sc.sym_yes), MAX(sc.asym_yes), MAX(sc.hist)\n"
                + "FROM " + R + ".tbmja_fact_tb_screen_new sc\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = sc.ben_reg_id\n"
                + "GROUP BY sc.ben_reg_id, DATE(sc.visit_date)"));
        // A person counts for a kind in [from, to] when they have a day of that kind in it: exactly one row then
        // has day in the range and prev_day (the person's previous day of that kind) before from, or none. A day
        // that is NULL comes first and is in no range; with no dates the person counts once, on first = 1.
        s.add(new Step("tbmja_agg_screen_day", "INSERT INTO " + R + ".tbmja_agg_screen_day_new\n"
                + "  (state_id, district_id, tu_id, facility_id, village_id, vanset_id,\n"
                + "   cxr, xpres, tested, pos, rif, drtb, tx, sput, naat, cxrd, kind, day, prev_day, first, people)\n"
                + "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, g.sput, g.naat, g.cxrd,\n"
                + "       e.kind, e.day, e.prev_day, e.first, COUNT(*)\n"
                + "FROM (\n"
                + "  SELECT k.ben_reg_id, k.kind, k.day,\n"
                + "         LAG(k.day) OVER w prev_day,\n"
                + "         ROW_NUMBER() OVER w = 1 first\n"
                + "  FROM (\n"
                + "    SELECT ben_reg_id, 0 kind, day FROM " + R + ".tbmja_stg_screen_day\n"
                + "    UNION ALL SELECT ben_reg_id, 1, day FROM " + R + ".tbmja_stg_screen_day WHERE sym = 1\n"
                + "    UNION ALL SELECT ben_reg_id, 2, day FROM " + R + ".tbmja_stg_screen_day WHERE asym = 1\n"
                + "    UNION ALL SELECT ben_reg_id, 3, day FROM " + R + ".tbmja_stg_screen_day WHERE hist = 1\n"
                + "    UNION ALL SELECT ben_reg_id, 4, day FROM " + R + ".tbmja_stg_screen_day WHERE sym = 1 OR asym = 1\n"
                + "  ) k\n"
                + "  WINDOW w AS (PARTITION BY k.ben_reg_id, k.kind ORDER BY k.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "         g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, g.sput, g.naat, g.cxrd,\n"
                + "         e.kind, e.day, e.prev_day, e.first"));
        // the geo list's screened column: same people (a live mapping and address, not Assam), by address village
        // and the mapping's own van (CoverageService.screenedByRow filters teams on mp.VanID)
        s.add(new Step("tbmja_agg_screened_village", "INSERT INTO " + R + ".tbmja_agg_screened_village_new\n"
                + "  (village_id, van_id, day, prev_day, first, people)\n"
                + "SELECT m.village_id, m.van_id, e.day, e.prev_day, e.first, COUNT(*)\n"
                + "FROM (\n"
                + "  SELECT d.ben_reg_id, d.day, LAG(d.day) OVER w prev_day, ROW_NUMBER() OVER w = 1 first\n"
                + "  FROM " + R + ".tbmja_stg_screen_day d\n"
                + "  WHERE d.sym = 1 OR d.asym = 1\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "WHERE m.is_assam = 0 AND m.village_id IS NOT NULL\n"
                + "GROUP BY m.village_id, m.van_id, e.day, e.prev_day, e.first"));

        // ---- matrix, unscreened and analysis: as above, a person aged at their first visit (ageBand)
        s.add(new Step("tbmja_stg_matrix_day", "INSERT INTO " + R + ".tbmja_stg_matrix_day (ben_reg_id, day, ts, sym, cxr_ref, tn_ref, sympt)\n"
                + "SELECT sc.ben_reg_id, DATE(sc.visit_date), MIN(sc.visit_date), MAX(sc.sym_yes = 1 OR sc.asym_yes = 1),\n"
                + "       MAX(sc.cxr_ref), MAX(sc.tn_ref), MAX(sc.sym_yes)\n"
                + "FROM " + R + ".tbmja_fact_tb_screen_new sc\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = sc.ben_reg_id\n"
                + "GROUP BY sc.ben_reg_id, DATE(sc.visit_date)"));
        // x_next: the person's first day of x on or after this day (days in descending order, NULL days last)
        String next = "CASE WHEN d.day IS NULL THEN NULL ELSE MIN(CASE WHEN d.%s = 1 THEN d.day END) OVER (PARTITION BY d.ben_reg_id\n"
                + "           ORDER BY d.day DESC ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) END %s,\n";
        s.add(new Step("tbmja_agg_matrix_day", "INSERT INTO " + R + ".tbmja_agg_matrix_day_new\n"
                + "  (state_id, district_id, tu_id, facility_id, village_id, vanset_id, sex, preg, cxr, tested,\n"
                + "   day, prev_day, first, age_band, sym_next, cxr_next, tn_next, f_age_band, f_sym, f_cxr, f_tn,\n"
                + "   xpres, sympt_next, f_sympt, people)\n"
                + "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex, g.sex = 'F' AND IFNULL(b.pregnant, 0) = 1,\n"
                + "       g.cxr, g.tested, e.day, e.prev_day, e.first, " + ageBand("m.dob", "COALESCE(m.created_date, CURDATE())") + ",\n"
                + "       e.sym_next, e.cxr_next, e.tn_next,\n"
                + "       CASE WHEN e.first = 1 THEN " + ageBand("m.dob", "COALESCE(m.created_date, CURDATE())") + " ELSE 0 END,\n"
                + "       CASE WHEN e.first = 1 THEN e.f_sym ELSE 0 END, CASE WHEN e.first = 1 THEN e.f_cxr ELSE 0 END,\n"
                + "       CASE WHEN e.first = 1 THEN e.f_tn ELSE 0 END,\n"
                + "       g.xpres, e.sympt_next, CASE WHEN e.first = 1 THEN e.f_sympt ELSE 0 END, COUNT(*)\n"
                + "FROM (\n"
                + "  SELECT d.ben_reg_id, d.day, d.ts,\n"
                + "         LAG(d.day) OVER w prev_day, ROW_NUMBER() OVER w = 1 first,\n"
                + "         " + next.formatted("sym", "sym_next")
                + "         " + next.formatted("cxr_ref", "cxr_next")
                + "         " + next.formatted("tn_ref", "tn_next")
                + "         " + next.formatted("sympt", "sympt_next")
                + "         MIN(d.ts) OVER p f_ts, MAX(d.sym) OVER p f_sym, MAX(d.cxr_ref) OVER p f_cxr, MAX(d.tn_ref) OVER p f_tn,\n"
                + "         MAX(d.sympt) OVER p f_sympt\n"
                + "  FROM " + R + ".tbmja_stg_matrix_day d\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day), p AS (PARTITION BY d.ben_reg_id)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24"));
        s.add(new Step("tbmja_agg_unscreened", "INSERT INTO " + R + ".tbmja_agg_unscreened_new\n"
                + "  (state_id, district_id, tu_id, facility_id, village_id, vanset_id, sex, preg, child15, reg, day, prev_day, first, people)\n"
                + "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex, g.sex = 'F' AND IFNULL(b.pregnant, 0) = 1,\n"
                + "       m.dob IS NOT NULL AND TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15, e.reg, e.day, e.prev_day, e.first, COUNT(*)\n"
                + "FROM (\n"
                + "  SELECT ben_reg_id, 1 reg, CAST(NULL AS DATE) day, CAST(NULL AS DATE) prev_day, 1 first\n"
                + "  FROM " + R + ".tbmja_stg_ben_agg\n"
                + "  UNION ALL\n"
                + "  SELECT d.ben_reg_id, 0, d.day, LAG(d.day) OVER w, ROW_NUMBER() OVER w = 1\n"
                + "  FROM " + R + ".tbmja_stg_screen_day d\n"
                + "  WHERE d.sym = 1 OR d.asym = 1\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13"));
        s.add(new Step("tbmja_agg_analysis", "INSERT INTO " + R + ".tbmja_agg_analysis_new\n"
                + "  (state_id, district_id, tu_id, facility_id, village_id, vanset_id, day, sex, age_band, pos, a_tn, a_cxr, sym_p, sym_n, people)\n"
                + analysisSelect(R, false)));

        // ---- the export's TB columns: newest row per person of each table, as TbScreeningService.attachTbColumns
        // reads them (latestByBen: rows of the person, ORDER BY id DESC, first wins)
        String tb = "INSERT INTO " + R + ".tbmja_fact_ben_tb_new ";
        s.add(new Step("tbmja_fact_ben_tb.diagnostics", tb
                + "(ben_reg_id, d_id, d_cxr_done, d_cxr_result, d_tn_done, d_tn_result)\n"
                + "SELECT x.ben_reg_id, x.id, x.is_digital_chest_xray_conducted, x.digital_chest_xray_result,\n"
                + "       x.is_truenat_conducted, x.truenat_result\n"
                + "FROM (SELECT t.*, ROW_NUMBER() OVER (PARTITION BY t.ben_reg_id ORDER BY t.id DESC) rn\n"
                + "      FROM " + I + ".tb_stoptb_diagnostics t WHERE t.deleted = 0 AND t.ben_reg_id IS NOT NULL) x\n"
                + "WHERE x.rn = 1"));
        s.add(new Step("tbmja_fact_ben_tb.screening", tb + "(ben_reg_id, s_id, s_sym)\n"
                + "SELECT * FROM (SELECT x.ben_reg_id, x.id, x.sympotomatic\n"
                + "  FROM (SELECT t.ben_reg_id, t.id, t.sympotomatic,\n"
                + "               ROW_NUMBER() OVER (PARTITION BY t.ben_reg_id ORDER BY t.id DESC) rn\n"
                + "        FROM " + I + ".tb_screening t WHERE t.deleted = 0 AND t.ben_reg_id IS NOT NULL) x\n"
                + "  WHERE x.rn = 1) n\n"
                + "ON DUPLICATE KEY UPDATE s_id = n.id, s_sym = n.sympotomatic"));
        s.add(new Step("tbmja_fact_ben_tb.suspected", tb
                + "(ben_reg_id, p_id, p_is_tb_confirmed, p_is_confirmed, p_sputum, p_cxr, p_cxr_done)\n"
                + "SELECT * FROM (SELECT x.benRegID, x.id, x.is_tb_confirmed, x.is_confirmed, x.sputum_test_result,\n"
                + "                      x.chest_xray_result, x.is_chest_xray_done\n"
                + "  FROM (SELECT t.*, ROW_NUMBER() OVER (PARTITION BY t.benRegID ORDER BY t.id DESC) rn\n"
                + "        FROM " + I + ".tb_suspected t WHERE t.benRegID IS NOT NULL) x\n"
                + "  WHERE x.rn = 1) n\n"
                + "ON DUPLICATE KEY UPDATE p_id = n.id, p_is_tb_confirmed = n.is_tb_confirmed, p_is_confirmed = n.is_confirmed,\n"
                + "  p_sputum = n.sputum_test_result, p_cxr = n.chest_xray_result, p_cxr_done = n.is_chest_xray_done"));
        s.add(new Step("tbmja_fact_ben_tb.confirmed", tb + "(ben_reg_id, c_id)\n"
                + "SELECT * FROM (SELECT t.benRegID, MAX(t.id) id FROM " + I + ".tb_confirmed_cases t\n"
                + "  WHERE t.benRegID IS NOT NULL GROUP BY t.benRegID) n\n"
                + "ON DUPLICATE KEY UPDATE c_id = n.id"));
        s.add(new Step("tbmja_fact_ben_tb.stopTbVisit", tb + "(ben_reg_id, v_id, v_category)\n"
                + "SELECT * FROM (SELECT x.BeneficiaryRegID, x.BenVisitID, x.VisitCategory\n"
                + "  FROM (SELECT t.BeneficiaryRegID, t.BenVisitID, t.VisitCategory,\n"
                + "               ROW_NUMBER() OVER (PARTITION BY t.BeneficiaryRegID ORDER BY t.BenVisitID DESC) rn\n"
                + "        FROM " + I + ".t_benvisitdetail t\n"
                + "        WHERE (t.Deleted = 0 OR t.Deleted IS NULL) AND t.BeneficiaryRegID IS NOT NULL\n"
                + "          AND LOWER(IFNULL(t.VisitCategory,'')) LIKE '%stop%tb%') x\n"
                + "  WHERE x.rn = 1) n\n"
                + "ON DUPLICATE KEY UPDATE v_id = n.BenVisitID, v_category = n.VisitCategory"));
        return s;
    }

    /** An uploaded table (SyncService.sources): its van column and sync-date columns (either may be null). */
    record SyncTable(String schema, String table, String van, String synced, String syncedSnake) {
        /** The row's sync time: the newer of the two columns when both exist (SyncService.Source.syncedExpr). */
        String syncedExpr() {
            if (synced == null) return "t.`" + syncedSnake + "`";
            if (syncedSnake == null) return "t.`" + synced + "`";
            return "GREATEST(COALESCE(t.`" + synced + "`, t.`" + syncedSnake + "`), COALESCE(t.`" + syncedSnake + "`, t.`" + synced + "`))";
        }
    }

    /**
     * Last sync per van (SyncService.lastSyncByVan) over every uploaded table: one statement per table, each
     * keeping the newest time per van. Read by the dashboard's "data as of" and camp sync columns.
     */
    static List<Step> vanSync(String R, List<SyncTable> tables) {
        List<Step> s = new ArrayList<>();
        for (SyncTable t : tables) {
            String at = t.syncedExpr();
            s.add(new Step("tbmja_fact_van_sync." + t.schema() + "." + t.table(),
                    "INSERT INTO " + R + ".tbmja_fact_van_sync_new (van_id, last_sync)\n"
                            + "SELECT * FROM (SELECT t.`" + t.van() + "` van, MAX(" + at + ") at\n"
                            + "  FROM `" + t.schema() + "`.`" + t.table() + "` t\n"
                            + "  WHERE t.`" + t.van() + "` IS NOT NULL AND " + at + " IS NOT NULL\n"
                            + "  GROUP BY t.`" + t.van() + "`) n\n"
                            + "ON DUPLICATE KEY UPDATE last_sync = GREATEST(last_sync, n.at)"));
        }
        return s;
    }

    /** Statements that empty the working tables and create fresh {@code _new} copies. */
    static List<String> prepare(String R) {
        List<String> out = new ArrayList<>();
        for (String t : STAGING) out.add("TRUNCATE TABLE " + R + "." + t);
        for (String t : SWAPPED) {
            out.add("DROP TABLE IF EXISTS " + R + "." + t + "_old");
            out.add("DROP TABLE IF EXISTS " + R + "." + t + "_new");
            out.add("CREATE TABLE " + R + "." + t + "_new LIKE " + R + "." + t);
        }
        // the van-set key hashes the whole list of an address's vans (default limit 1024 characters)
        out.add("SET SESSION group_concat_max_len = 1048576");
        return out;
    }

    /** One atomic RENAME: live -> _old, _new -> live. */
    static String swap(String R) {
        return swap(R, java.util.Set.of());
    }

    /** As above, leaving out the copies not rebuilt this run ({@code unchanged}: their live table stays). */
    static String swap(String R, java.util.Set<String> unchanged) {
        List<String> parts = new ArrayList<>();
        for (String t : swapped()) {
            if (unchanged.contains(t)) continue;
            parts.add(R + "." + t + " TO " + R + "." + t + "_old");
            parts.add(R + "." + t + "_new TO " + R + "." + t);
        }
        return "RENAME TABLE " + String.join(",\n  ", parts);
    }

    /** Drops the swapped-out tables and empties the working tables. */
    static List<String> cleanup(String R) {
        List<String> out = new ArrayList<>();
        for (String t : swapped()) out.add("DROP TABLE IF EXISTS " + R + "." + t + "_old");
        for (String t : STAGING) out.add("TRUNCATE TABLE " + R + "." + t);
        return out;
    }

    /** After a failure: drop the half-built copies. */
    static List<String> abandon(String R) {
        List<String> out = new ArrayList<>();
        for (String t : swapped()) out.add("DROP TABLE IF EXISTS " + R + "." + t + "_new");
        for (String t : STAGING) out.add("TRUNCATE TABLE " + R + "." + t);
        return out;
    }
}
