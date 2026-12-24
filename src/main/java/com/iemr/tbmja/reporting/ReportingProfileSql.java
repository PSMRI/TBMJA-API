package com.iemr.tbmja.reporting;

import com.iemr.tbmja.support.Limits;

import java.util.ArrayList;
import java.util.List;

/**
 * The denormalised tables the beneficiary profile, the household block, X-ray documents and the village
 * household count read in db_reporting (TbScreeningService.beneficiaryProfileReporting), built each night
 * with only the columns and rows those screens use.
 *
 * <p>Each table is made from its own SELECT ({@code CREATE TABLE ... AS SELECT ... LIMIT 0}), so every column
 * keeps the source column's type (BIT, TINYINT(1), DECIMAL ...) and the profile shows exactly what the source
 * row would show. Column names are the source names (the profile code reads them by name), prefixed by their
 * section in {@code tbmja_fact_ben_profile}.
 */
final class ReportingProfileSql {

    private ReportingProfileSql() { }

    /** Document types the X-ray viewer shows (TbScreeningService.XRAY_IMAGE_TYPES). */
    static final String XRAY_IMAGE_TYPES = "'XRAY_CHEST', 'XRAY_CHEST_ANNOTATED'";

    /**
     * A table built from scratch each night: {@code shape} makes the empty {@code _new} copy (LIMIT 0, so
     * nothing is read), {@code keys} are added to it, then {@code fill} fills it.
     */
    record Derived(String name, String shape, List<String> keys, List<ReportingEtlSql.Step> fill) { }

    /** The derived tables, swapped with the rest. */
    static final List<String> NAMES = List.of("tbmja_fact_ben_profile", "tbmja_fact_tb_suspected", "tbmja_fact_tb_document",
            "tbmja_fact_tb_result", "tbmja_fact_form_answer", "tbmja_fact_household_member", "tbmja_dim_household",
            "tbmja_fact_ben_regid", "tbmja_fact_household_first", "tbmja_agg_household_day", "tbmja_agg_screen_week",
            "tbmja_fact_camp_event", "tbmja_agg_area_screen", "tbmja_agg_area_reg", "tbmja_agg_gap_age",
            "tbmja_agg_unscreened_area", "tbmja_agg_person_day", "tbmja_agg_reg_area", "tbmja_agg_household_camp",
            "tbmja_agg_analysis_camp", "tbmja_agg_screen_week_camp", "tbmja_agg_analysis_day");

    /** The tables {@link #campEvents}, {@link #areaScreen} and {@link #areaReg} build (Reporting.areaWhere reads them). */
    static final List<String> AREA_TABLES = List.of("tbmja_fact_camp_event", "tbmja_agg_area_screen", "tbmja_agg_area_reg",
            "tbmja_agg_gap_age", "tbmja_agg_unscreened_area", "tbmja_agg_person_day", "tbmja_agg_reg_area",
            "tbmja_agg_household_camp", "tbmja_agg_analysis_camp", "tbmja_agg_screen_week_camp", "tbmja_agg_analysis_day");

    /** DROP old copies, CREATE the empty {@code _new} copy, its keys, and the live table on the first run. */
    static List<String> prepare(String R, Derived d) {
        List<String> out = new ArrayList<>();
        String t = R + "." + d.name();
        out.add("DROP TABLE IF EXISTS " + t + "_old");
        out.add("DROP TABLE IF EXISTS " + t + "_new");
        out.add("CREATE TABLE " + t + "_new AS\n" + d.shape() + "\nLIMIT 0");
        if (!d.keys().isEmpty()) out.add("ALTER TABLE " + t + "_new " + String.join(", ", d.keys()));
        out.add("CREATE TABLE IF NOT EXISTS " + t + " LIKE " + t + "_new");
        return out;
    }

    // ------------------------------------------------------------------ profile: newest row per id, per section

    /**
     * One section of tbmja_fact_ben_profile: the newest row ({@code order}) of {@code source} per id, for
     * each id column in {@code keys} (a row matches the profile's "col IN (ids)" by any of them).
     * {@code cols} are "expression alias" pairs; the alias is the name the live query returns.
     */
    record Section(String prefix, String source, List<String> keys, String where, String order, List<String[]> cols,
                   String unionOrder) {
        Section(String prefix, String source, List<String> keys, String where, String order, List<String[]> cols) {
            this(prefix, source, keys, where, order, cols, null);
        }
    }

    private static String[] c(String expr, String alias) {
        return new String[] {expr, alias};
    }

    private static String[] c(String col) {
        return new String[] {"t." + col, col};
    }

    private static List<String[]> cols(String... names) {
        List<String[]> out = new ArrayList<>();
        for (String n : names) out.add(c(n));
        return out;
    }

    static List<Section> sections(String I, String D) {
        List<Section> s = new ArrayList<>();
        // profile.screening: WHERE ben_reg_id = :id AND deleted = 0 ORDER BY id DESC LIMIT 1
        s.add(new Section("s", I + ".tb_screening t", List.of("t.ben_reg_id"), "t.deleted = 0", "t.id DESC", cols(
                "id", "ben_reg_id", "visit_date", "cough_check", "blood_check", "fever_check", "rise_of_fever",
                "loss_of_appetite", "weight_check", "sweats_check", "chest_pain", "shortness_of_breath", "fatigue",
                "failure_to_gain_weight", "decreased_activity_or_playfulness", "others", "history_check", "drugs_check",
                "family_check", "asymptomatic", "sympotomatic", "hiv_status", "key_population_risk_factors",
                "recommended_for_liquid_culture", "vanID", "created_by", "SyncedDate", "vanSerialNo")));
        // profile.diagnostics: WHERE ben_reg_id = :id AND deleted = 0 ORDER BY id DESC LIMIT 1
        s.add(new Section("d", I + ".tb_stoptb_diagnostics t", List.of("t.ben_reg_id"), "t.deleted = 0", "t.id DESC", cols(
                "id", "ben_reg_id", "nikshay_id", "recommended_for_liquid_culture", "liquid_culture_result", "vanSerialNo",
                "truenat_result", "digital_chest_xray_result", "is_digital_chest_xray_conducted", "is_truenat_conducted")));
        // profile.confirmed: WHERE benRegID = :id ORDER BY id DESC LIMIT 1
        s.add(new Section("c", I + ".tb_confirmed_cases t", List.of("t.benRegID"), "1 = 1", "t.id DESC", cols(
                "id", "benRegID", "date_of_death", "place_of_death", "reason_for_death", "treatment_start_date", "regimen_type")));
        // profile.visits: newest visit of the ids (ORDER BY VisitDateTime DESC)
        s.add(new Section("v", I + ".t_benvisitdetail t", List.of("t.BeneficiaryRegID"), "(t.Deleted = 0 OR t.Deleted IS NULL)",
                "t.VisitDateTime DESC, t.BenVisitID DESC", cols(
                "BenVisitID", "VisitCode", "VisitDateTime", "PregnancyStatus", "CreatedBy", "VanID", "VanSerialNo",
                "VisitCategory", "BeneficiaryRegID")));
        // profile.exam: by beneficiary_reg_id or ben_id, rows with vitals first, then newest
        List<String[]> exam = cols("id", "pulse_rate", "systolic_bp", "diastolic_bp", "random_blood_sugar");
        exam.add(c("(t.pulse_rate IS NOT NULL OR t.systolic_bp IS NOT NULL OR t.random_blood_sugar IS NOT NULL)", "present"));
        s.add(new Section("e", I + ".tb_stoptb_general_examination t", List.of("t.beneficiary_reg_id", "t.ben_id"),
                "(t.deleted = 0 OR t.deleted IS NULL)",
                "(t.pulse_rate IS NOT NULL OR t.systolic_bp IS NOT NULL OR t.random_blood_sugar IS NOT NULL) DESC, t.id DESC", exam,
                "y.`present` DESC, y.`id` DESC"));
        // profile.refer
        s.add(new Section("r", I + ".t_benreferdetails t", List.of("t.BeneficiaryRegID"), "(t.Deleted = 0 OR t.Deleted IS NULL)",
                "t.benReferID DESC", List.of(c("t.benReferID", "benReferID"), c("t.ReferredToInstituteName", "ReferredToInstituteName"),
                c("t.ReferralReason", "ReferralReason"), c("t.CreatedDate", "CreatedDate"))));
        // profile.abha
        s.add(new Section("h", I + ".t_healthid t", List.of("t.BeneficiaryRegID"), "t.Deleted = 0", "t.HID DESC",
                List.of(c("t.HID", "HID"), c("t.HealthIdNumber", "HealthIdNumber"))));
        // latestPhyRow: by BeneficiaryRegID, or by the visit (BenVisitID / VisitCode) of one of the ids' visits
        String phyKeys = "%s t\n  LEFT JOIN " + I + ".t_benvisitdetail bv ON bv.BenVisitID = t.BenVisitID";
        s.add(new Section("pv", phyKeys.formatted(I + ".t_phy_vitals"), List.of("t.BeneficiaryRegID", "bv.BeneficiaryRegID"),
                "(t.Deleted = 0 OR t.Deleted IS NULL)", "t.ID DESC", cols(
                "ID", "Temperature", "PulseRate", "RespiratoryRate", "SystolicBP_1stReading", "DiastolicBP_1stReading",
                "AverageSystolicBP", "AverageDiastolicBP", "BloodGlucose_Random", "rbs", "spo2", "Hemoglobin"), "y.`ID` DESC"));
        s.add(new Section("pa", phyKeys.formatted(I + ".t_phy_anthropometry"), List.of("t.BeneficiaryRegID", "bv.BeneficiaryRegID"),
                "(t.Deleted = 0 OR t.Deleted IS NULL)", "t.ID DESC", cols(
                "ID", "Height_cm", "Weight_Kg", "BMI", "MidUpperArmCircumference_MUAC_cm"), "y.`ID` DESC"));
        // loadGeo / loadHouseholdContacts / the card's reproductive status: the ids' rmnch rows, newest first
        String rm = D + ".i_beneficiarydetails_rmnch t";
        String live = "(t.Deleted = 0 OR t.Deleted IS NULL)";
        s.add(new Section("rmd", rm, List.of("t.BeneficiaryRegID"), live + " AND NULLIF(TRIM(t.digipin), '') IS NOT NULL",
                "t.beneficiaryDetails_RmnchId DESC", List.of(c("t.beneficiaryDetails_RmnchId", "rid"), c("t.digipin", "digipin"))));
        s.add(new Section("rmg", rm, List.of("t.BeneficiaryRegID"), live + " AND COALESCE(t.latitude, t.gpsLatitude) IS NOT NULL"
                + " AND COALESCE(t.longitude, t.gpsLongitude) IS NOT NULL", "t.beneficiaryDetails_RmnchId DESC", List.of(
                c("t.beneficiaryDetails_RmnchId", "rid"), c("COALESCE(t.latitude, t.gpsLatitude)", "lat"),
                c("COALESCE(t.longitude, t.gpsLongitude)", "lng"))));
        s.add(new Section("rmh", rm, List.of("t.BeneficiaryRegID"), live + " AND t.houseoldId IS NOT NULL",
                "t.beneficiaryDetails_RmnchId DESC", List.of(c("t.beneficiaryDetails_RmnchId", "rid"), c("t.houseoldId", "houseoldId"))));
        s.add(new Section("rmr", rm, List.of("t.BeneficiaryRegID"), "t.reproductiveStatusId IN (1, 2)",
                "t.beneficiaryDetails_RmnchId DESC", List.of(c("t.beneficiaryDetails_RmnchId", "rid"),
                c("t.reproductiveStatusId", "rmnchReproductiveStatusId"))));
        return s;
    }

    static String col(Section s, String alias) {
        return s.prefix() + "__" + alias;
    }

    /** The profile table's shape: id_key plus every section's columns, all nullable (LEFT JOIN ... ON 1 = 0). */
    static String profileShape(List<Section> sections) {
        StringBuilder sel = new StringBuilder("SELECT CAST(NULL AS SIGNED) id_key");
        StringBuilder from = new StringBuilder("FROM (SELECT 1 z) z");
        int i = 0;
        for (Section s : sections) {
            String a = "j" + (i++);
            // the section's source with the alias t renamed, so each joins once
            String src = s.source().replaceAll("\\bt\\b", a).replaceAll("\\bbv\\b", a + "v");
            String[] parts = src.split("\n  LEFT JOIN ", 2);
            from.append("\nLEFT JOIN ").append(parts[0]).append(" ON 1 = 0");
            if (parts.length > 1) from.append("\nLEFT JOIN ").append(parts[1].replaceFirst(" ON .*", " ON 1 = 0"));
            for (String[] cc : s.cols()) {
                sel.append(",\n  ").append(cc[0].replaceAll("\\bt\\.", a + ".")).append(" `").append(col(s, cc[1])).append('`');
            }
        }
        return sel + "\n" + from;
    }

    /** INSERT ... ON DUPLICATE KEY UPDATE of one section: its newest row per id. */
    static ReportingEtlSql.Step sectionStep(String R, Section s) {
        List<String> names = new ArrayList<>();
        List<String> sel = new ArrayList<>();
        List<String> upd = new ArrayList<>();
        for (String[] cc : s.cols()) {
            names.add("`" + col(s, cc[1]) + "`");
            sel.add(cc[0] + " `" + cc[1] + "`");
            upd.add("`" + col(s, cc[1]) + "` = n.`" + cc[1] + "`");
        }
        List<String> keyed = new ArrayList<>();
        for (String k : s.keys()) {
            keyed.add("SELECT * FROM (SELECT " + k + " k, " + String.join(", ", sel) + ",\n"
                    + "         ROW_NUMBER() OVER (PARTITION BY " + k + " ORDER BY " + s.order() + ") rn\n"
                    + "  FROM " + s.source() + "\n  WHERE " + s.where() + " AND " + k + " IS NOT NULL) q WHERE q.rn = 1");
        }
        List<String> out = new ArrayList<>();
        for (String[] cc : s.cols()) out.add("x.`" + cc[1] + "`");
        // by several id columns: each column's newest row per id, then the newest of those per id
        String rows = keyed.size() == 1 ? keyed.get(0)
                : "SELECT * FROM (SELECT y.*, ROW_NUMBER() OVER (PARTITION BY y.k ORDER BY " + s.unionOrder() + ") rn2\n"
                + "  FROM (" + String.join("\n  UNION ALL\n  ", keyed) + ") y) w WHERE w.rn2 = 1";
        String sql = "INSERT INTO " + R + ".tbmja_fact_ben_profile_new (id_key, " + String.join(", ", names) + ")\n"
                + "SELECT * FROM (SELECT x.k, " + String.join(", ", out) + "\n"
                + "  FROM (" + rows + ") x) n\n"
                + "ON DUPLICATE KEY UPDATE " + String.join(", ", upd);
        return new ReportingEtlSql.Step("tbmja_fact_ben_profile." + s.prefix(), sql);
    }

    // ------------------------------------------------------------------ the tables

    static List<Derived> tables(String I, String D, String R) {
        List<Derived> out = new ArrayList<>();
        List<Section> sections = sections(I, D);
        List<ReportingEtlSql.Step> fill = new ArrayList<>();
        for (Section s : sections) fill.add(sectionStep(R, s));
        out.add(new Derived("tbmja_fact_ben_profile", profileShape(sections),
                List.of("MODIFY id_key BIGINT NOT NULL", "ADD PRIMARY KEY (id_key)"), fill));

        // profile.suspected / stopTbIds / cxrAiIds: every tb_suspected row, the columns the profile shows
        String sus = "SELECT t.id, t.ben_id, t.benRegID, t.followups, t.is_sputum_collected, t.nikshay_id, t.is_referred,\n"
                + "       t.sputum_submitted, t.sputum_test_result, t.visit_date, t.visit_label, t.type_of_tb_case,\n"
                + "       t.reason_for_suspicion, t.is_chest_xray_done, t.chest_xray_result, t.referral_facility,\n"
                + "       t.is_tb_confirmed, t.is_drtb_confirmed, t.is_confirmed, t.vanSerialNo, t.reason_for_refusal_xray,\n"
                + "       t.reason_for_refusal_mtb, t.reason_for_refusal_mdrrif, t.reason_for_refusal_sputum, t.mdr_rif_result\n"
                + "FROM " + I + ".tb_suspected t";
        out.add(new Derived("tbmja_fact_tb_suspected", sus, List.of("ADD PRIMARY KEY (id)", "ADD KEY ix_sus_reg (benRegID, id)",
                "ADD KEY ix_sus_ben (ben_id, id)"), List.of(new ReportingEtlSql.Step("tbmja_fact_tb_suspected",
                "INSERT INTO " + R + ".tbmja_fact_tb_suspected_new\n" + sus))));

        // loadDocuments / documentForBeneficiary: live X-ray images
        String doc = "SELECT t.id, t.beneficiary_id, t.order_type, t.asset_type, t.document_type, t.content_type,\n"
                + "       t.created_date, t.s3_path, t.deleted\n"
                + "FROM " + I + ".tb_diagnostic_document t\n"
                + "WHERE t.document_type IN (" + XRAY_IMAGE_TYPES + ") AND (t.deleted = 0 OR t.deleted IS NULL)";
        out.add(new Derived("tbmja_fact_tb_document", doc, List.of("ADD PRIMARY KEY (id)", "ADD KEY ix_doc_ben (beneficiary_id, id)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_tb_document", "INSERT INTO " + R + ".tbmja_fact_tb_document_new\n" + doc))));

        // loadResults / loadCxrAi: live device and AI results
        String res = "SELECT t.id, t.beneficiary_id, t.result_type, t.provider_status, t.result_summary, t.tb_presence,\n"
                + "       t.tb_confidence, t.drug_resistance_presence, t.created_date, t.raw_response_json, t.deleted\n"
                + "FROM " + I + ".tb_diagnostic_result t\n"
                + "WHERE (t.deleted = 0 OR t.deleted IS NULL)";
        out.add(new Derived("tbmja_fact_tb_result", res, List.of("ADD PRIMARY KEY (id)", "ADD KEY ix_res_ben (beneficiary_id, id)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_tb_result", "INSERT INTO " + R + ".tbmja_fact_tb_result_new\n" + res))));

        // loadForms: the answers of each beneficiary's newest response per form, flattened
        String form = "SELECT fr.beneficiaryId, f.formUuid, fr.responseId, fr.status, COALESCE(fr.submittedAt, fr.createdAt) `at`,\n"
                + "       (SELECT COUNT(*) FROM " + I + ".t_form_response r2\n"
                + "             WHERE r2.formId = fr.formId AND r2.beneficiaryId = fr.beneficiaryId) responses,\n"
                + "       sr.sectionResponseId, sq.sectionId, fs.sectionName, fs.displayOrder section_order,\n"
                + "       sq.displayOrder question_order, qr.questionResponseId, sq.questionId, sq.questionText,\n"
                + "       COALESCE(NULLIF(TRIM(qo.optionLabel), ''), qr.answerText) answer\n"
                + "FROM " + I + ".t_form_response fr\n"
                + "JOIN " + I + ".t_dynamic_form f ON f.formId = fr.formId\n"
                + "JOIN " + I + ".t_section_response sr ON sr.responseId = fr.responseId\n"
                + "JOIN " + I + ".t_question_response qr ON qr.sectionResponseId = sr.sectionResponseId\n"
                + "JOIN " + I + ".t_section_question sq ON sq.questionId = qr.questionId\n"
                + "LEFT JOIN " + I + ".t_form_section fs ON fs.sectionId = sq.sectionId\n"
                + "LEFT JOIN " + I + ".t_question_option qo ON qo.optionId = qr.optionId\n"
                + "WHERE fr.responseId = (SELECT MAX(r3.responseId) FROM " + I + ".t_form_response r3\n"
                + "                        WHERE r3.formId = fr.formId AND r3.beneficiaryId = fr.beneficiaryId)";
        out.add(new Derived("tbmja_fact_form_answer", form, List.of("ADD KEY ix_form_ben (beneficiaryId, formUuid)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_form_answer", "INSERT INTO " + R + ".tbmja_fact_form_answer_new\n" + form))));

        // loadHouseholdContacts: the members (live rmnch rows of a household) with the name of their details
        // row (by BeneficiaryRegID, else the mapping's, as in the live COALESCE(d, d2))
        String member = "SELECT t.beneficiaryDetails_RmnchId rid, t.houseoldId, t.BeneficiaryRegID id,\n"
                + "       t.FamilyHeadRelation rel, t.age rmAge,\n"
                + "       COALESCE(d.FirstName, m.first_name) FirstName, COALESCE(d.LastName, m.last_name) LastName,\n"
                + "       COALESCE(d.Gender, m.gender) Gender, COALESCE(d.DOB, m.dob) DOB\n"
                + "FROM " + D + ".i_beneficiarydetails_rmnch t\n"
                + "LEFT JOIN " + R + ".tbmja_stg_det_reg dr ON dr.ben_reg_id = t.BeneficiaryRegID\n"
                + "LEFT JOIN " + D + ".i_beneficiarydetails d ON d.BeneficiaryDetailsId = dr.details_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_map_new m ON m.id = (SELECT MIN(m2.id) FROM " + R + ".tbmja_fact_ben_map_new m2\n"
                + "                                              WHERE m2.ben_reg_id = t.BeneficiaryRegID)\n"
                + "WHERE t.houseoldId IS NOT NULL AND t.BeneficiaryRegID IS NOT NULL AND (t.Deleted = 0 OR t.Deleted IS NULL)";
        out.add(new Derived("tbmja_fact_household_member", member,
                List.of("ADD PRIMARY KEY (rid)", "ADD KEY ix_member_hh (houseoldId, rid)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_household_member", "INSERT INTO " + R + ".tbmja_fact_household_member_new\n" + member))));

        // households: the profile's household block and GPS, the village summary's household count
        String hh = "SELECT t.houseHoldDetailsId, t.houseoldId, t.familyHeadName, t.familyName, t.totalHhMembers,\n"
                + "       t.digipin, t.gpsLatitude, t.gpsLongitude, t.villageid, t.Deleted\n"
                + "FROM " + D + ".i_householddetails t";
        out.add(new Derived("tbmja_dim_household", hh, List.of("ADD PRIMARY KEY (houseHoldDetailsId)",
                "ADD KEY ix_hh_id (houseoldId, houseHoldDetailsId)", "ADD KEY ix_hh_village (villageid)"),
                List.of(new ReportingEtlSql.Step("tbmja_dim_household", "INSERT INTO " + R + ".tbmja_dim_household_new\n" + hh))));

        // withStopTbIds: BenRegId -> AMRIT BeneficiaryID, only for the ids documents, results and forms are keyed by.
        // A JOIN to the id list, not IN (... UNION ...): MySQL runs that IN once per mapping row (DEPENDENT SUBQUERY).
        String regid = "SELECT rm.BenRegId, rm.BeneficiaryID\n"
                + "FROM " + D + ".m_beneficiaryregidmapping rm\n"
                + "JOIN (\n"
                + "  SELECT t.beneficiary_id AS bid FROM " + I + ".tb_diagnostic_document t WHERE t.beneficiary_id IS NOT NULL\n"
                + "  UNION SELECT t.beneficiary_id FROM " + I + ".tb_diagnostic_result t WHERE t.beneficiary_id IS NOT NULL\n"
                + "  UNION SELECT t.beneficiaryId FROM " + I + ".t_form_response t WHERE t.beneficiaryId IS NOT NULL\n"
                + ") ids ON ids.bid = rm.BeneficiaryID\n"
                + "WHERE rm.BenRegId IS NOT NULL";
        out.add(new Derived("tbmja_fact_ben_regid", regid, List.of("ADD KEY ix_regid_reg (BenRegId)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_ben_regid", "INSERT INTO " + R + ".tbmja_fact_ben_regid_new\n" + regid))));

        // households: each household's first registered member (earliest registration, then lowest BenRegId), the
        // one member a household is counted on (TbScreeningService.householdReporting)
        String first = "SELECT x.household_id, x.ben_reg_id\n"
                + "FROM (SELECT h.household_id, m.ben_reg_id,\n"
                + "             ROW_NUMBER() OVER (PARTITION BY h.household_id\n"
                + "                                ORDER BY m.created_date IS NULL, m.created_date, m.ben_reg_id) rn\n"
                + "      FROM " + R + ".tbmja_fact_ben_map_new m\n"
                + "      JOIN " + R + ".tbmja_fact_ben_household_new h ON h.ben_reg_id = m.ben_reg_id) x\n"
                + "WHERE x.rn = 1";
        out.add(new Derived("tbmja_fact_household_first", first,
                List.of("ADD PRIMARY KEY (household_id)", "ADD KEY ix_hhfirst_ben (ben_reg_id)"),
                List.of(new ReportingEtlSql.Step("tbmja_fact_household_first",
                        "INSERT INTO " + R + ".tbmja_fact_household_first_new\n" + first))));

        // households summed instead of counted (TbScreeningService.householdAgg): each household once, on its first
        // member's registration day, area, van set and team, the same people as Reporting.mapWhere (no Assam;
        // tbmja_stg_ben_agg holds one row per person). A household falls in one group, so a SUM is its distinct count.
        String hhDay = householdDay(R, false);
        out.add(new Derived("tbmja_agg_household_day", hhDay, List.of("ADD KEY ix_hhday_day (day)"),
                List.of(new ReportingEtlSql.Step("tbmja_agg_household_day",
                        "INSERT INTO " + R + ".tbmja_agg_household_day_new\n" + hhDay))));

        out.add(new Derived("tbmja_agg_screen_week", screenWeek(R), List.of("ADD KEY ix_scrweek_day (basis, day)"),
                List.of(new ReportingEtlSql.Step("tbmja_agg_screen_week",
                        "INSERT INTO " + R + ".tbmja_agg_screen_week_new\n" + screenWeek(R)))));

        out.add(derived(R, "tbmja_fact_camp_event", campEvents(R),
                List.of("ADD KEY ix_campev_ben (ben_reg_id)", "ADD KEY ix_campev_multi (camp_multi)")));
        out.add(derived(R, "tbmja_agg_area_screen", areaScreen(R), areaKeys("ix_areascr", "day")));
        out.add(derived(R, "tbmja_agg_area_reg", areaReg(R), areaKeys("ix_areareg", "reg_day")));
        out.add(derived(R, "tbmja_agg_gap_age", gapAge(R), withRegDay(areaKeys("ix_gapage", "day"), "ix_gapage")));
        out.add(derived(R, "tbmja_agg_unscreened_area", unscreenedArea(R),
                withRegDay(areaKeys("ix_unscrarea", "day"), "ix_unscrarea")));
        out.add(derived(R, "tbmja_agg_person_day", personDay(R), withRegDay(areaKeys("ix_persday", "day"), "ix_persday")));
        out.add(derived(R, "tbmja_agg_reg_area", regArea(R), areaKeys("ix_regarea", "day")));
        out.add(derived(R, "tbmja_agg_household_camp", householdDay(R, true), areaKeys("ix_hhcamp", "day")));
        out.add(derived(R, "tbmja_agg_analysis_camp", ReportingEtlSql.analysisSelect(R, true), areaKeys("ix_anacamp", "day")));
        List<String> weekKeys = new ArrayList<>(areaKeys("ix_wkcamp", "day"));
        weekKeys.add("ADD KEY ix_wkcamp_basis (basis, day)");
        out.add(derived(R, "tbmja_agg_screen_week_camp", screenWeek(R, true), weekKeys));
        out.add(derived(R, "tbmja_agg_analysis_day", analysisDay(R), areaKeys("ix_anaday", "day")));
        return out;
    }

    private static Derived derived(String R, String name, String select, List<String> keys) {
        return new Derived(name, select, keys,
                List.of(new ReportingEtlSql.Step(name, "INSERT INTO " + R + "." + name + "_new\n" + select)));
    }

    /** A date key and one (area, date) key per area level, as on tbmja_agg_screen_day. */
    private static List<String> areaKeys(String prefix, String day) {
        List<String> keys = new ArrayList<>();
        keys.add("ADD KEY " + prefix + "_day (" + day + ")");
        for (String level : List.of("state", "district", "tu", "facility", "village")) {
            keys.add("ADD KEY " + prefix + "_" + level + " (" + level + "_id, " + day + ")");
        }
        return keys;
    }

    /**
     * Households summed instead of counted (TbScreeningService.householdAgg): each household once, on its first
     * member's registration day, area, van set and team. With {@code campDays} (tbmja_agg_household_camp) the first
     * member once per camp day, for the camp-status limit (Reporting.areaWhere).
     */
    static String householdDay(String R, boolean campDays) {
        String camp = campDays ? ", ce.camp_van, ce.camp_day, ce.camp_prev, camp_first" : "";
        return "SELECT g.day, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       g.perm_state, g.perm_district, g.perm_sub_district, m.perm_village, g.team_van_id, g.team_name,\n"
                + (campDays ? "       " + AREA_CAMP + ",\n" : "")
                + "       COUNT(*) households\n"
                + "FROM " + R + ".tbmja_fact_household_first_new hf\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = hf.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = hf.ben_reg_id\n"
                + (campDays ? "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = hf.ben_reg_id\n" : "")
                + "GROUP BY g.day, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "         g.perm_state, g.perm_district, g.perm_sub_district, m.perm_village, g.team_van_id, g.team_name" + camp;
    }

    /**
     * tbmja_agg_reg_day with each person's age on their registration (r_age: Y up to 15 years, O older, U no birth
     * date) and once per camp day: the registered people for TbIndicatorService.enumerated, and for the
     * registrations and coverage counts with a camp-status limit (Reporting.areaWhere).
     */
    static String regArea(String R) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.day,\n"
                + "       g.perm_state, g.perm_district, g.perm_sub_district, g.team_van_id, g.team_name, g.sex, g.reached,\n"
                + "       CASE WHEN m.dob IS NULL THEN 'U' WHEN TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15 THEN 'Y' ELSE 'O' END r_age,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM " + R + ".tbmja_stg_ben_agg g\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = g.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = g.ben_reg_id\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.day,\n"
                + "         g.perm_state, g.perm_district, g.perm_sub_district, g.team_van_id, g.team_name, g.sex, g.reached, r_age,\n"
                + "         ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /** {@code keys} and a registration-day key, for the queries by registration date. */
    private static List<String> withRegDay(List<String> keys, String prefix) {
        List<String> out = new ArrayList<>(keys);
        out.add("ADD KEY " + prefix + "_reg (reg_day)");
        return out;
    }

    /**
     * The camp-status limit (Reporting.mapWhere: an address-owner row of the person whose van, the person's village
     * and the row's day are a visit day of a matching camp) pre-computed: one row per person, van and day that
     * passes the visit-day check (tbmja_agg_camp_day), with the person's previous such day (camp_prev), whether it
     * is their first (camp_first) and whether their days are on more than one van (camp_multi).
     *
     * <p>A camp is one van in one village, and the person's village is fixed, so when all of a person's days are on
     * one van they can match one camp only: they match it on exactly one row, the one whose day is in the camp's
     * window and whose camp_prev is before its start (or none). Reporting.areaWhere turns that into a sum; a person
     * on two vans could match two camps, so then (none today) the per-person query is used.</p>
     */
    static String campEvents(String R) {
        return "SELECT x.ben_reg_id, x.van_id camp_van, x.day camp_day,\n"
                + "       LAG(x.day) OVER w camp_prev,\n"
                + "       ROW_NUMBER() OVER w = 1 camp_first,\n"
                + "       MIN(x.van_id) OVER (PARTITION BY x.ben_reg_id) <> MAX(x.van_id) OVER (PARTITION BY x.ben_reg_id) camp_multi\n"
                + "FROM (\n"
                + "  SELECT DISTINCT m.ben_reg_id, o.van_id, DATE(o.created_date) day\n"
                + "  FROM " + R + ".tbmja_fact_ben_map_new m\n"
                + "  JOIN " + R + ".tbmja_fact_addr_owner_new o ON o.address_id = m.address_id\n"
                + "  JOIN " + R + ".tbmja_agg_camp_day_new c\n"
                + "    ON c.van_id = o.van_id AND c.village_id = m.village_id AND c.day = DATE(o.created_date)\n"
                + "  WHERE m.is_assam = 0\n"
                + ") x\n"
                + "WINDOW w AS (PARTITION BY x.ben_reg_id ORDER BY x.day, x.van_id)";
    }

    /** The person's flags (tbmja_stg_ben_agg g, tbmja_fact_ben b) and camp days (ce), as both area tables group them. */
    private static final String AREA_FLAGS = "g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, g.sput, g.naat, g.cxrd,\n"
            + "       COALESCE(b.xabn, 0) xabn, COALESCE(b.sputc, 0) sputc";
    private static final String AREA_CAMP = "ce.camp_van, ce.camp_day, ce.camp_prev, COALESCE(ce.camp_first, 1) camp_first";
    private static final String AREA_GROUP = "g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
            + "         g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, g.sput, g.naat, g.cxrd, xabn, sputc";

    /**
     * The follow-up lists' ageing (TbIndicatorService.gapAgeingSql) pre-computed: one row per screening day of the
     * people who can be on a list, with the person's next screening day (next_day), their latest symptomatic day up
     * to it (sym_upto, sym_seen when that row's day is NULL) and their first TB positive and RR/MDR-TB days
     * (pos_day, drtb_day, from tbmja_fact_tb_suspected as the per-person query reads them).
     *
     * <p>The person's last screening day in a period is the one row whose day is in it and whose next_day is after
     * it (or none); they were symptomatic in the period when sym_upto is on or after its start: every symptomatic
     * day in the period is a screening day up to that last one. Without a period (and by registration date) the
     * row is their last one (next_day NULL) and sym_seen covers all their days.</p>
     */
    static String gapAge(String R) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.day reg_day,\n"
                + "       g.xpres, g.pos, g.drtb, g.tx, g.sput, g.naat, g.cxrd,\n"
                + "       e.day, e.next_day, e.sym_upto, e.sym_seen, dx.pos_day, dx.drtb_day,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT d.ben_reg_id, d.day, LEAD(d.day) OVER w next_day,\n"
                + "         MAX(CASE WHEN d.sym = 1 THEN d.day END) OVER (w ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) sym_upto,\n"
                + "         MAX(d.sym) OVER (w ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) sym_seen,\n"
                + "         MAX(d.sym) OVER (PARTITION BY d.ben_reg_id) sym_ever\n"
                + "  FROM " + R + ".tbmja_stg_screen_day d\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN (\n"
                + "  SELECT sp.benRegID ben,\n"
                + "         MIN(CASE WHEN sp.sputum_test_result = 'TB Positive' THEN DATE(sp.visit_date) END) pos_day,\n"
                + "         MIN(CASE WHEN sp.is_drtb_confirmed = 1 THEN DATE(sp.visit_date) END) drtb_day\n"
                + "  FROM " + R + ".tbmja_fact_tb_suspected_new sp\n"
                + "  WHERE sp.benRegID IS NOT NULL AND (sp.sputum_test_result = 'TB Positive' OR sp.is_drtb_confirmed = 1)\n"
                + "  GROUP BY sp.benRegID\n"
                + ") dx ON dx.ben = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = e.ben_reg_id\n"
                // only the people a list can hold (TbIndicatorService.GAPS, symptomatic on any day at most)
                + "WHERE ((g.sput = 0 OR g.cxrd = 0) AND (g.xpres = 1 OR e.sym_ever = 1))\n"
                + "   OR (g.sput = 1 AND g.naat = 0) OR (g.drtb = 1 AND g.tx = 0) OR (g.pos = 1 AND g.tx = 0)\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, reg_day,\n"
                + "         g.xpres, g.pos, g.drtb, g.tx, g.sput, g.naat, g.cxrd, e.day, e.next_day, e.sym_upto, e.sym_seen,\n"
                + "         dx.pos_day, dx.drtb_day, ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /**
     * tbmja_agg_unscreened (TbScreeningService.unscreenedAgg) with what the registration date and the camp-status
     * limit need: each person's row (reg = 1) with their registration day and whether they were ever screened with a
     * symptom answer (scr_ever), and their symptom-answer days (reg = 0), once per camp day (Reporting.areaWhere).
     * child15 is on the registration date, as on tbmja_agg_unscreened.
     */
    static String unscreenedArea(String R) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex,\n"
                + "       g.sex = 'F' AND IFNULL(b.pregnant, 0) = 1 preg,\n"
                + "       m.dob IS NOT NULL AND TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15 child15,\n"
                + "       e.reg, e.reg_day, e.scr_ever, e.day, e.prev_day, e.first,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT a.ben_reg_id, 1 reg, a.day reg_day,\n"
                + "         EXISTS (SELECT 1 FROM " + R + ".tbmja_stg_screen_day s WHERE s.ben_reg_id = a.ben_reg_id\n"
                + "                 AND (s.sym = 1 OR s.asym = 1)) scr_ever,\n"
                + "         CAST(NULL AS DATE) day, CAST(NULL AS DATE) prev_day, 1 first\n"
                + "  FROM " + R + ".tbmja_stg_ben_agg a\n"
                + "  UNION ALL\n"
                + "  SELECT d.ben_reg_id, 0, NULL, 0, d.day, LAG(d.day) OVER w, ROW_NUMBER() OVER w = 1\n"
                + "  FROM " + R + ".tbmja_stg_screen_day d\n"
                + "  WHERE d.sym = 1 OR d.asym = 1\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex, preg, child15,\n"
                + "         e.reg, e.reg_day, e.scr_ever, e.day, e.prev_day, e.first, ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /**
     * The screened matrix (TbScreeningService.matrixAgg) and the outcomes per month, sex and age
     * (TbIndicatorService.breakdownAggSql) pre-computed for the registration date and the camp-status limit, as
     * tbmja_agg_matrix_day: one row per person and screening day (each person once per camp day), first in a period
     * on the row whose day is in it and whose prev_day is before it. On it: the band of their age on their
     * registration date (age_band, as every dashboard age) and their next day on or after it with a symptomatic, asymptomatic or
     * history answer (sym_next, asym_next, hist_next): they had one in the period when that day is in it. Their first
     * row also holds the same for all their days (f_*, f_month: month of their first visit) and their registration
     * (reg_day, r_month, r_age: Y up to 15 years old on the registration time, O older, U no birth date).
     */
    static String personDay(String R) {
        String next = "CASE WHEN d.day IS NULL THEN NULL ELSE MIN(CASE WHEN d.%s = 1 THEN d.day END) OVER (PARTITION BY d.ben_reg_id\n"
                + "           ORDER BY d.day DESC ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) END %s,\n";
        String first = "CASE WHEN e.first = 1 THEN %s END %s";
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex,\n"
                + "       g.sex = 'F' AND IFNULL(b.pregnant, 0) = 1 preg,\n"
                + "       g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, COALESCE(b.sputc, 0) sputc, e.day, e.prev_day, e.first,\n"
                + "       " + Reporting.ageBand("m.dob", "COALESCE(m.created_date, CURDATE())") + " age_band,\n"
                + "       e.sym_next, e.asym_next, e.hist_next,\n"
                + "       " + first.formatted(Reporting.ageBand("m.dob", "COALESCE(m.created_date, CURDATE())"), "f_age_band") + ",\n"
                + "       " + first.formatted("DATE_FORMAT(e.f_ts, '%Y-%m')", "f_month") + ",\n"
                + "       " + first.formatted("e.f_sym", "f_sym") + ", " + first.formatted("e.f_asym", "f_asym") + ", "
                + first.formatted("e.f_hist", "f_hist") + ",\n"
                + "       " + first.formatted("g.day", "reg_day") + ", " + first.formatted("DATE_FORMAT(m.created_date, '%Y-%m')", "r_month") + ",\n"
                + "       " + first.formatted("CASE WHEN m.dob IS NULL THEN 'U' WHEN TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE())) <= 15"
                + " THEN 'Y' ELSE 'O' END", "r_age") + ",\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT d.ben_reg_id, d.day, d.ts, LAG(d.day) OVER w prev_day, ROW_NUMBER() OVER w = 1 first,\n"
                + "         " + next.formatted("sym", "sym_next")
                + "         " + next.formatted("asym", "asym_next")
                + "         " + next.formatted("hist", "hist_next")
                + "         MIN(d.ts) OVER p f_ts, MAX(d.sym) OVER p f_sym, MAX(d.asym) OVER p f_asym, MAX(d.hist) OVER p f_hist\n"
                + "  FROM (SELECT x.ben_reg_id, x.day, x.ts, s.sym, s.asym, s.hist\n"
                + "        FROM " + R + ".tbmja_stg_matrix_day x\n"
                + "        JOIN " + R + ".tbmja_stg_screen_day s ON s.ben_reg_id = x.ben_reg_id AND s.day <=> x.day) d\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day), p AS (PARTITION BY d.ben_reg_id)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex, preg,\n"
                + "         g.cxr, g.xpres, g.tested, g.pos, g.rif, g.drtb, g.tx, sputc, e.day, e.prev_day, e.first, age_band,\n"
                + "         e.sym_next, e.asym_next, e.hist_next, f_age_band, f_month, f_sym, f_asym, f_hist, reg_day, r_month, r_age,\n"
                + "         ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /**
     * tbmja_agg_screen_day with the breakdown's two more flags (xabn, sputc) and the person's camp days: each
     * (kind, day) row of a person once per camp day (once, camp_first 1, with none). A person counts once for a
     * period and camp limit on the row that is first in both (TbIndicatorService.firstInRange, Reporting.areaWhere).
     */
    static String areaScreen(String R) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       " + AREA_FLAGS + ",\n"
                + "       e.kind, e.day, e.prev_day, e.first,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT k.ben_reg_id, k.kind, k.day, LAG(k.day) OVER w prev_day, ROW_NUMBER() OVER w = 1 first\n"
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
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY " + AREA_GROUP + ",\n"
                + "         e.kind, e.day, e.prev_day, e.first, ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /**
     * Every person of tbmja_stg_ben_agg once (once per camp day), by registration day (reg_day), with their flags and
     * their screening on any date: any_scr (a tbmja_fact_tb_screen row), sym / asym / hist (MAX over their rows,
     * NULL without one). The breakdown's enumerated people and the counts by registration date are sums of it.
     */
    static String areaReg(String R) {
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.day reg_day,\n"
                + "       " + AREA_FLAGS + ",\n"
                + "       p.ben_reg_id IS NOT NULL any_scr, p.sym, p.asym, p.hist,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM " + R + ".tbmja_stg_ben_agg g\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = g.ben_reg_id\n"
                + "LEFT JOIN (SELECT d.ben_reg_id, MAX(d.sym) sym, MAX(d.asym) asym, MAX(d.hist) hist\n"
                + "           FROM " + R + ".tbmja_stg_screen_day d GROUP BY d.ben_reg_id) p ON p.ben_reg_id = g.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = g.ben_reg_id\n"
                + "GROUP BY " + AREA_GROUP + ", reg_day,\n"
                + "         any_scr, p.sym, p.asym, p.hist, ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }

    /**
     * The weekly chart summed instead of counted (TbScreeningService.weeklyAgg): one row per person and day of the
     * live (del0) screening rows, for each way the chart dates a week ({@code basis}):
     * <ul>
     *   <li>D (no dateBasis): week of the visit, else of the registration; the period is on the registration (reg_day);</li>
     *   <li>S (dateBasis=screening): week and period on the visit;</li>
     *   <li>R (dateBasis=registration): week and period on the registration, one row per person.</li>
     * </ul>
     * prev_in_week is the person's previous day in the same week, prev_sym their previous symptomatic day in it: a
     * person counts once in a week, on the row whose day is in the range and whose previous day is before its start.
     * Only the weeks the chart can still show are kept (the chart's last weeks, one more for a later day, one more so
     * each kept week is whole before its previous days are taken).
     */
    static String screenWeek(String R) {
        return screenWeek(R, false);
    }

    /**
     * {@link #screenWeek}, with {@code campDays} (tbmja_agg_screen_week_camp) each row once per camp day of the
     * person (ReportingProfileSql.campEvents), for the camp-status limit (Reporting.areaWhere).
     */
    static String screenWeek(String R, boolean campDays) {
        String g = R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = sc.ben_reg_id";
        String sc = R + ".tbmja_fact_tb_screen_new sc";
        String kept = "DATE_SUB(CURDATE(), INTERVAL " + (Limits.WEEKLY_WEEKS + 1) + " WEEK)";
        String read = "DATE_SUB(CURDATE(), INTERVAL " + (Limits.WEEKLY_WEEKS + 2) + " WEEK)";
        String week = "PARTITION BY x.basis, x.ben_reg_id, YEARWEEK(x.day, 1) ORDER BY x.day";
        return "SELECT y.basis, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       g.cxr, g.xpres, g.pos, g.tx, y.sym, y.day, y.prev_in_week, y.prev_sym,\n"
                + "       CASE WHEN y.basis = 'D' THEN g.day END reg_day,\n"
                + (campDays ? "       " + AREA_CAMP + ",\n" : "")
                + "       COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT x.basis, x.ben_reg_id, x.day, x.sym,\n"
                + "         LAG(x.day) OVER (" + week + ") prev_in_week,\n"
                + "         MAX(CASE WHEN x.sym = 1 THEN x.day END) OVER (" + week
                + " ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) prev_sym\n"
                + "  FROM (\n"
                + "    SELECT 'D' basis, sc.ben_reg_id, COALESCE(DATE(sc.visit_date), g.day) day, MAX(sc.sym_yes) sym\n"
                + "    FROM " + sc + " JOIN " + g + "\n"
                + "    WHERE sc.del0 = 1 AND COALESCE(DATE(sc.visit_date), g.day) >= " + read + "\n"
                + "    GROUP BY sc.ben_reg_id, COALESCE(DATE(sc.visit_date), g.day)\n"
                + "    UNION ALL\n"
                + "    SELECT 'S', sc.ben_reg_id, DATE(sc.visit_date), MAX(sc.sym_yes)\n"
                + "    FROM " + sc + " JOIN " + g + "\n"
                + "    WHERE sc.del0 = 1 AND sc.visit_date >= " + read + "\n"
                + "    GROUP BY sc.ben_reg_id, DATE(sc.visit_date)\n"
                + "    UNION ALL\n"
                + "    SELECT 'R', sc.ben_reg_id, g.day, MAX(sc.sym_yes)\n"
                + "    FROM " + sc + " JOIN " + g + "\n"
                + "    WHERE sc.del0 = 1 AND g.day >= " + read + "\n"
                + "    GROUP BY sc.ben_reg_id, g.day\n"
                + "  ) x\n"
                + ") y\n"
                + "JOIN " + g.replace("sc.ben_reg_id", "y.ben_reg_id") + "\n"
                + (campDays ? "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = y.ben_reg_id\n" : "")
                + "WHERE y.day >= " + kept + "\n"
                + "GROUP BY y.basis, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "         g.cxr, g.xpres, g.pos, g.tx, y.sym, y.day, y.prev_in_week, y.prev_sym, reg_day"
                + (campDays ? ", ce.camp_van, ce.camp_day, ce.camp_prev, camp_first" : "");
    }

    /**
     * The analysis slice by screening date (TbScreeningService.analysisSliceAgg, dateBasis=screening): one row per
     * person and day of their live (del0) screening rows with a visit date. A person counts on their first day in
     * the period (prev_day before it); their age band is on their registration date (as every dashboard age), and
     * sp_next / sn_next (their next day, from this one, with sym_present / sym_no = 1) say whether a row in the
     * period has it. Each row once per camp day of the person (Reporting.areaWhere).
     */
    static String analysisDay(String R) {
        String next = "MIN(CASE WHEN d.%s = 1 THEN d.day END) OVER (PARTITION BY d.ben_reg_id\n"
                + "           ORDER BY d.day DESC ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) %s";
        return "SELECT g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex,\n"
                + "       " + Reporting.ageBand("m.dob", "COALESCE(m.created_date, CURDATE())") + " age_band,\n"
                + "       g.pos, IFNULL(b.a_tn, 0) a_tn, IFNULL(b.a_cxr, 0) a_cxr, e.day, e.prev_day, e.first, e.sp_next, e.sn_next,\n"
                + "       " + AREA_CAMP + ", COUNT(*) people\n"
                + "FROM (\n"
                + "  SELECT d.ben_reg_id, d.day, d.ts, LAG(d.day) OVER w prev_day, ROW_NUMBER() OVER w = 1 first,\n"
                + "         " + next.formatted("sp", "sp_next") + ",\n"
                + "         " + next.formatted("sn", "sn_next") + "\n"
                + "  FROM (SELECT sc.ben_reg_id, DATE(sc.visit_date) day, MIN(sc.visit_date) ts, MAX(sc.sym_present) sp, MAX(sc.sym_no) sn\n"
                + "        FROM " + R + ".tbmja_fact_tb_screen_new sc\n"
                + "        WHERE sc.del0 = 1 AND sc.visit_date IS NOT NULL\n"
                + "        GROUP BY sc.ben_reg_id, DATE(sc.visit_date)) d\n"
                + "  WINDOW w AS (PARTITION BY d.ben_reg_id ORDER BY d.day)\n"
                + ") e\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = e.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_ben_new b ON b.ben_reg_id = e.ben_reg_id\n"
                + "LEFT JOIN " + R + ".tbmja_fact_camp_event_new ce ON ce.ben_reg_id = e.ben_reg_id\n"
                + "GROUP BY g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id, g.sex, age_band,\n"
                + "         g.pos, a_tn, a_cxr, e.day, e.prev_day, e.first, e.sp_next, e.sn_next,\n"
                + "         ce.camp_van, ce.camp_day, ce.camp_prev, camp_first";
    }
}
