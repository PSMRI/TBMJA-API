/*
 * AMRIT – Accessible Medical Records via Integrated Technology
 * Integrated EHR (Electronic Health Records) Solution
 *
 * Copyright (C) "Piramal Swasthya Management and Research Institute"
 *
 * This file is part of AMRIT.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see https://www.gnu.org/licenses/.
 */
package com.iemr.tbmja.repo.iemr;


import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import com.iemr.tbmja.dto.clinicalassessment.listing.AppTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.DeviceTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.IdentityRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.ScreeningRecord;

/**
 * Read-only queries the listing job needs on the Stop TB records (db_iemr) and the beneficiary details
 * (db_identity, read on the same connection). Every query works on a batch of
 * beneficiaries, so one batch costs a fixed number of queries.
 */
@Repository
public class CaseEvidenceRepo {





	private final NamedParameterJdbcTemplate jdbc;

	public CaseEvidenceRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** The database clock. The change log and the review lock use it, so the job does too. */
	public LocalDateTime databaseNow() {
		return jdbc.queryForObject("SELECT NOW()", Map.of(), LocalDateTime.class);
	}

	/** Every beneficiary with a Stop TB screening, app test or device order (first run). */
	public List<Long> findAllBeneficiaries() {
		return jdbc.queryForList("""
				SELECT s.ben_reg_id FROM tb_screening s
				 WHERE s.ben_reg_id IS NOT NULL AND (s.deleted IS NULL OR s.deleted = 0)
				UNION
				SELECT d.ben_reg_id FROM tb_stoptb_diagnostics d
				 WHERE d.ben_reg_id IS NOT NULL AND (d.deleted IS NULL OR d.deleted = 0)
				UNION
				SELECT rm.BenRegId FROM tb_diagnostic_order o
				  JOIN db_identity.m_beneficiaryregidmapping rm
				    ON rm.BeneficiaryID = o.beneficiary_id AND (rm.Deleted IS NULL OR rm.Deleted = 0)
				 WHERE (o.deleted IS NULL OR o.deleted = 0) AND o.order_type IN ('XRAY_CHEST', 'MTB', 'MTB_PLUS')
				""", Map.of(), Long.class);
	}

	/**
	 * Beneficiaries whose screening, app tests, device orders or results reached this server in
	 * [{@code since}, {@code until}), from the trigger-fed t_sync_change_log. Its time is the arrival time
	 * here, so a camp that syncs days late is still picked up.
	 */
	public List<Long> findChangedBeneficiaries(LocalDateTime since, LocalDateTime until) {
		return jdbc.queryForList("""
				SELECT DISTINCT COALESCE(l.ben_reg_id, rm.BenRegId) AS benRegID
				  FROM t_sync_change_log l
				  LEFT JOIN db_identity.m_beneficiaryregidmapping rm
				         ON l.ben_reg_id IS NULL AND rm.BeneficiaryID = l.beneficiary_id
				        AND (rm.Deleted IS NULL OR rm.Deleted = 0)
				 WHERE l.changed_at >= :since AND l.changed_at < :until
				   AND l.entity IN ('tb_screening', 'diagnostics', 'diagnostic_order')
				   AND COALESCE(l.ben_reg_id, rm.BenRegId) IS NOT NULL
				""", Map.of("since", Timestamp.valueOf(since), "until", Timestamp.valueOf(until)), Long.class);
	}

	/**
	 * Beneficiaries with a Stop TB screening or app test whose date of birth is in [{@code from}, {@code to}).
	 * The details row is matched as in findIdentities: by VanSerialNo + VanID (synced from a van), or by its own
	 * ID only when the same user created it and the mapping and there is no van match. An extra beneficiary found
	 * here is harmless: the job re-reads the date of birth with findIdentities before deciding.
	 */
	public List<Long> findBornBetween(LocalDate from, LocalDate to) {
		return jdbc.queryForList("""
				SELECT p.BenRegId FROM (
				    -- 1. Details synced from a van: matched by VanSerialNo + VanID
				    SELECT m.BenRegId
				      FROM db_identity.i_beneficiarydetails bd
				      JOIN db_identity.i_beneficiarymapping m
				        ON m.BenDetailsId = bd.VanSerialNo AND m.VanID = bd.VanID
				       AND (m.Deleted IS NULL OR m.Deleted = 0)
				     WHERE bd.DOB >= :from AND bd.DOB < :to
				    UNION
				    -- 2. Details created on the server: matched by their own ID, same creator, no van match
				    SELECT m.BenRegId
				      FROM db_identity.i_beneficiarydetails bd
				      JOIN db_identity.i_beneficiarymapping m
				        ON m.BenDetailsId = bd.BeneficiaryDetailsId AND m.CreatedBy = bd.CreatedBy
				       AND (m.Deleted IS NULL OR m.Deleted = 0)
				     WHERE bd.DOB >= :from AND bd.DOB < :to
				       AND NOT EXISTS (SELECT 1 FROM db_identity.i_beneficiarydetails x
				                        WHERE x.VanSerialNo = m.BenDetailsId AND x.VanID = m.VanID)
				  ) p
				 WHERE EXISTS (SELECT 1 FROM tb_screening s WHERE s.ben_reg_id = p.BenRegId
				                  AND (s.deleted IS NULL OR s.deleted = 0))
				    OR EXISTS (SELECT 1 FROM tb_stoptb_diagnostics d WHERE d.ben_reg_id = p.BenRegId
				                  AND (d.deleted IS NULL OR d.deleted = 0))
				""", Map.of("from", from, "to", to), Long.class);
	}

	/** All screenings of the beneficiaries, latest first for each one. */
	public List<ScreeningRecord> findScreenings(Collection<Long> benRegIDs) {
		return jdbc.query("""
				SELECT s.id, s.ben_reg_id, s.vanID, s.provider_service_map_id,
				       GREATEST(COALESCE(s.createdDate, s.last_mod_date, s.visit_date),
				                COALESCE(s.last_mod_date, s.createdDate, s.visit_date)) AS recorded_at,
				       s.sympotomatic,
				       COALESCE(s.cough_check = 1 OR s.fever_check = 1 OR s.blood_check = 1 OR s.weight_check = 1
				             OR s.sweats_check = 1 OR s.rise_of_fever = 1 OR s.loss_of_appetite = 1
				             OR s.chest_pain = 1 OR s.shortness_of_breath = 1 OR s.fatigue = 1
				             OR s.failure_to_gain_weight = 1 OR s.decreased_activity_or_playfulness = 1, 0) AS any_symptom,
				       COALESCE(s.history_of_tb_in_last_five_yrs = 1 OR s.history_check = 1
				             OR s.contact_with_tb_patient = 1 OR s.family_check = 1
				             OR s.tobacco_user = 1 OR s.diabetic = 1, 0) AS any_risk_flag,
				       s.key_population_risk_factors, s.hiv_status
				  FROM tb_screening s
				 WHERE s.ben_reg_id IN (:ids) AND (s.deleted IS NULL OR s.deleted = 0)
				 ORDER BY s.ben_reg_id, COALESCE(s.visit_date, s.createdDate) DESC, s.id DESC
				""", Map.of("ids", benRegIDs), (rs, i) -> new ScreeningRecord(rs.getLong("id"), rs.getLong("ben_reg_id"),
				integer(rs, "vanID"), integer(rs, "provider_service_map_id"), dateTime(rs, "recorded_at"),
				rs.getString("sympotomatic"), rs.getInt("any_symptom") == 1, rs.getInt("any_risk_flag") == 1,
				rs.getString("key_population_risk_factors"), rs.getString("hiv_status")));
	}

	/** All app test rows of the beneficiaries, latest visit first for each one. */
	public List<AppTestRecord> findAppTests(Collection<Long> benRegIDs) {
		return jdbc.query("""
				SELECT d.id, d.ben_reg_id, d.vanID, d.provider_service_map_id,
				       GREATEST(d.created_date, COALESCE(d.last_mod_date, d.created_date)) AS recorded_at,
				       d.is_referred_for_digital_chest_xray, d.is_digital_chest_xray_conducted,
				       d.digital_chest_xray_result, d.is_referred_for_sputum_collection, d.is_truenat_conducted,
				       d.truenat_result
				  FROM tb_stoptb_diagnostics d
				 WHERE d.ben_reg_id IN (:ids) AND (d.deleted IS NULL OR d.deleted = 0)
				 ORDER BY d.ben_reg_id, COALESCE(d.visit_date, d.created_date) DESC, d.id DESC
				""", Map.of("ids", benRegIDs), (rs, i) -> new AppTestRecord(rs.getLong("id"), rs.getLong("ben_reg_id"),
				integer(rs, "vanID"), integer(rs, "provider_service_map_id"), dateTime(rs, "recorded_at"),
				bool(rs, "is_referred_for_digital_chest_xray"), bool(rs, "is_digital_chest_xray_conducted"),
				rs.getString("digital_chest_xray_result"), bool(rs, "is_referred_for_sputum_collection"),
				bool(rs, "is_truenat_conducted"), rs.getString("truenat_result")));
	}

	/**
	 * X-ray and NAAT device orders of the beneficiaries (by AMRIT ID), each with its own test's result, its provider
	 * and whether it has a document.
	 */
	public List<DeviceTestRecord> findDeviceTests(Collection<Long> beneficiaryIDs) {
		return jdbc.query("""
				SELECT o.beneficiary_id, o.external_order_id, o.order_type, o.status, o.vanID, o.created_date,
				       r.id AS result_id, r.result_summary, r.created_date AS result_at, o.provider_code,
				       EXISTS (SELECT 1 FROM tb_diagnostic_document d
				                WHERE d.external_order_id = o.external_order_id
				                  AND (d.deleted IS NULL OR d.deleted = 0)) AS has_document
				  FROM tb_diagnostic_order o
				  LEFT JOIN tb_diagnostic_result r
				         ON r.external_order_id = o.external_order_id
				        AND (r.result_type = o.order_type OR r.result_type IS NULL)
				        AND (r.deleted IS NULL OR r.deleted = 0)
				 WHERE o.beneficiary_id IN (:ids) AND (o.deleted IS NULL OR o.deleted = 0)
				   AND o.order_type IN ('XRAY_CHEST', 'MTB', 'MTB_PLUS')
				""", Map.of("ids", beneficiaryIDs),
				(rs, i) -> new DeviceTestRecord(rs.getLong("beneficiary_id"), rs.getString("external_order_id"),
						rs.getString("order_type"), rs.getString("status"), integer(rs, "vanID"),
						dateTime(rs, "created_date"), rs.getObject("result_id") != null,
						rs.getString("result_summary"), dateTime(rs, "result_at"), rs.getString("provider_code"),
						rs.getBoolean("has_document")));
	}

	/**
	 * Beneficiaries with a government-machine test waiting for its result that already has documents (listing rule
	 * D), without an open case that has rule D already. A document does not write to the change log, so when the
	 * documents reach this server after their order, the nightly run would not check the beneficiary again; this
	 * finds them. A closed rule D case (completed, referred or withdrawn) does not hide a later test: whether it is a
	 * new episode is decided when the beneficiary is checked.
	 * Starts from the open MANUAL_ENTRY orders (index idx_dorder_type_status_created), a small set.
	 */
	public List<Long> findGovtTestsAwaitingResult() {
		return jdbc.queryForList("""
				SELECT DISTINCT rm.BenRegId
				  FROM tb_diagnostic_order o
				  JOIN db_identity.m_beneficiaryregidmapping rm
				    ON rm.BeneficiaryID = o.beneficiary_id AND (rm.Deleted IS NULL OR rm.Deleted = 0)
				 WHERE o.order_type IN ('XRAY_CHEST', 'MTB', 'MTB_PLUS')
				   AND o.status = 'MANUAL_ENTRY'
				   AND (o.deleted IS NULL OR o.deleted = 0)
				   AND (o.provider_code IS NULL OR TRIM(o.provider_code) IN ('', 'GOVERNMENT'))
				   AND NOT EXISTS (SELECT 1 FROM tb_diagnostic_result r
				                    WHERE r.external_order_id = o.external_order_id
				                      AND (r.result_type = o.order_type OR r.result_type IS NULL)
				                      AND (r.deleted IS NULL OR r.deleted = 0)
				                      AND TRIM(COALESCE(r.result_summary, '')) <> '')
				   AND EXISTS (SELECT 1 FROM tb_diagnostic_document d
				                WHERE d.external_order_id = o.external_order_id
				                  AND (d.deleted IS NULL OR d.deleted = 0))
				   AND NOT EXISTS (SELECT 1 FROM t_clinical_assessment_case c
				                    WHERE c.BenRegID = rm.BenRegId AND c.Deleted = 0 AND c.ReasonAiInvalidCxr = 1
				                      AND c.Status IN ('PENDING_INITIAL', 'PENDING_RE_REVIEW', 'IN_REVIEW'))
				""", Map.of(), Long.class);
	}

	/**
	 * AMRIT ID and date of birth; the newest beneficiary mapping first when there are several. The details
	 * row is found by VanSerialNo + VanID first (van-registered beneficiaries), else by its own ID, but only
	 * when the same user created it and the mapping: the same number is often another person's row.
	 */
	public List<IdentityRecord> findIdentities(Collection<Long> benRegIDs) {
		return jdbc.query("""
				SELECT rm.BenRegId, rm.BeneficiaryID, bd.DOB
				  FROM db_identity.m_beneficiaryregidmapping rm
				  LEFT JOIN db_identity.i_beneficiarymapping m
				         ON m.BenRegId = rm.BenRegId AND (m.Deleted IS NULL OR m.Deleted = 0)
				  LEFT JOIN db_identity.i_beneficiarydetails bd
				         ON bd.BeneficiaryDetailsId = COALESCE(
				              (SELECT MAX(x.BeneficiaryDetailsId) FROM db_identity.i_beneficiarydetails x
				                WHERE x.VanSerialNo = m.BenDetailsId AND x.VanID = m.VanID),
				              (SELECT y.BeneficiaryDetailsId FROM db_identity.i_beneficiarydetails y
				                WHERE y.BeneficiaryDetailsId = m.BenDetailsId AND y.CreatedBy = m.CreatedBy))
				 WHERE rm.BenRegId IN (:ids)
				 ORDER BY rm.BenRegId, m.BenMapId DESC
				""", Map.of("ids", benRegIDs), (rs, i) -> {
			Long amritID = rs.getObject("BeneficiaryID") == null ? null : rs.getLong("BeneficiaryID");
			LocalDateTime dob = dateTime(rs, "DOB");
			LocalDate dateOfBirth = dob == null ? null : dob.toLocalDate();
			return new IdentityRecord(rs.getLong("BenRegId"), amritID, dateOfBirth);
		});
	}

	private static Integer integer(ResultSet rs, String column) throws SQLException {
		int value = rs.getInt(column);
		return rs.wasNull() ? null : value;
	}

	private static Boolean bool(ResultSet rs, String column) throws SQLException {
		boolean value = rs.getBoolean(column);
		return rs.wasNull() ? null : value;
	}

	private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toLocalDateTime();
	}
}
