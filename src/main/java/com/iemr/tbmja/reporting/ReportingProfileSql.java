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
            "tbmja_fact_ben_regid", "tbmja_fact_household_first", "tbmja_agg_household_day", "tbmja_agg_screen_week");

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

        // withStopTbIds: BenRegId -> AMRIT BeneficiaryID, only for the ids documents, results and forms are keyed by
        String regid = "SELECT rm.BenRegId, rm.BeneficiaryID\n"
                + "FROM " + D + ".m_beneficiaryregidmapping rm\n"
                + "WHERE rm.BenRegId IS NOT NULL AND rm.BeneficiaryID IN (\n"
                + "  SELECT t.beneficiary_id FROM " + I + ".tb_diagnostic_document t WHERE t.beneficiary_id IS NOT NULL\n"
                + "  UNION SELECT t.beneficiary_id FROM " + I + ".tb_diagnostic_result t WHERE t.beneficiary_id IS NOT NULL\n"
                + "  UNION SELECT t.beneficiaryId FROM " + I + ".t_form_response t WHERE t.beneficiaryId IS NOT NULL)";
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
        String hhDay = "SELECT g.day, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       g.perm_state, g.perm_district, g.perm_sub_district, m.perm_village, g.team_van_id, g.team_name,\n"
                + "       COUNT(*) households\n"
                + "FROM " + R + ".tbmja_fact_household_first_new hf\n"
                + "JOIN " + R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = hf.ben_reg_id\n"
                + "JOIN " + R + ".tbmja_fact_ben_map_new m ON m.ben_reg_id = hf.ben_reg_id\n"
                + "GROUP BY g.day, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "         g.perm_state, g.perm_district, g.perm_sub_district, m.perm_village, g.team_van_id, g.team_name";
        out.add(new Derived("tbmja_agg_household_day", hhDay, List.of("ADD KEY ix_hhday_day (day)"),
                List.of(new ReportingEtlSql.Step("tbmja_agg_household_day",
                        "INSERT INTO " + R + ".tbmja_agg_household_day_new\n" + hhDay))));

        out.add(new Derived("tbmja_agg_screen_week", screenWeek(R), List.of("ADD KEY ix_scrweek_day (basis, day)"),
                List.of(new ReportingEtlSql.Step("tbmja_agg_screen_week",
                        "INSERT INTO " + R + ".tbmja_agg_screen_week_new\n" + screenWeek(R)))));
        return out;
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
        String g = R + ".tbmja_stg_ben_agg g ON g.ben_reg_id = sc.ben_reg_id";
        String sc = R + ".tbmja_fact_tb_screen_new sc";
        String kept = "DATE_SUB(CURDATE(), INTERVAL " + (Limits.WEEKLY_WEEKS + 1) + " WEEK)";
        String read = "DATE_SUB(CURDATE(), INTERVAL " + (Limits.WEEKLY_WEEKS + 2) + " WEEK)";
        String week = "PARTITION BY x.basis, x.ben_reg_id, YEARWEEK(x.day, 1) ORDER BY x.day";
        return "SELECT y.basis, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "       g.cxr, g.xpres, g.pos, g.tx, y.sym, y.day, y.prev_in_week, y.prev_sym,\n"
                + "       CASE WHEN y.basis = 'D' THEN g.day END reg_day, COUNT(*) people\n"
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
                + "WHERE y.day >= " + kept + "\n"
                + "GROUP BY y.basis, g.state_id, g.district_id, g.tu_id, g.facility_id, g.village_id, g.vanset_id,\n"
                + "         g.cxr, g.xpres, g.pos, g.tx, y.sym, y.day, y.prev_in_week, y.prev_sym, reg_day";
    }
}
