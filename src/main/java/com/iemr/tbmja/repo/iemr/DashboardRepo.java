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
import java.util.List;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardAssessmentRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardCaseRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardFilter;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.VillageResponse;

/**
 * Read queries of the doctor's dashboard (PRD 1 "Dashboard: Clinical Assessment Indicators"). Every query is
 * limited to the camps passed in, which the service takes from the doctor's linked camps. Withdrawn cases are
 * never counted. The village is the beneficiary's current village, else the permanent one.
 */
@Repository
public class DashboardRepo {

	/**
	 * The case and the beneficiary's newest identity mapping with details and address, found by
	 * VanSerialNo + VanID first (van-registered beneficiaries), else by their own ID; see
	 * BeneficiaryDetailsRepo#findProfile.
	 */
	private static final String CASE_AND_PERSON = """
			  FROM t_clinical_assessment_case c
			  LEFT JOIN db_identity.i_beneficiarymapping m
			         ON m.BenMapId = (SELECT MAX(m2.BenMapId) FROM db_identity.i_beneficiarymapping m2
			                           WHERE m2.BenRegId = c.BenRegID AND m2.Deleted = false)
			  LEFT JOIN db_identity.i_beneficiarydetails d
			         ON d.BeneficiaryDetailsId = COALESCE(
			              (SELECT x.BeneficiaryDetailsId FROM db_identity.i_beneficiarydetails x
			                WHERE x.VanSerialNo = m.BenDetailsId AND x.VanID = m.VanID LIMIT 1),
			              m.BenDetailsId)
			  LEFT JOIN db_identity.i_beneficiaryaddress a
			         ON a.BenAddressID = COALESCE(
			              (SELECT x.BenAddressID FROM db_identity.i_beneficiaryaddress x
			                WHERE x.VanSerialNo = m.BenAddressId AND x.VanID = m.VanID LIMIT 1),
			              m.BenAddressId)
			""";

	private final NamedParameterJdbcTemplate jdbc;

	public DashboardRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Every case the period touches: listed in the period, or with an assessment submitted in the period, or
	 * whose person has an X-ray image saved in the period.
	 */
	public List<DashboardCaseRow> findCases(DashboardFilter filter) {
		MapSqlParameterSource params = params(filter);
		String villageCondition = "";
		if (filter.getVillageID() != null) {
			villageCondition = """
					   AND (CASE WHEN a.CurrVillageId IS NOT NULL THEN a.CurrVillageId ELSE a.PermVillageId END) = :villageID
					""";
			params.addValue("villageID", filter.getVillageID());
		}
		return jdbc.query("""
				SELECT c.CaseID, c.Status, c.StatusBeforeReview, c.DateListed, d.Gender, d.DOB,
				       LOWER(COALESCE(s.key_population_risk_factors, '')) LIKE '%pregnan%' AS pregnant,
				       EXISTS (SELECT 1 FROM tb_diagnostic_document doc
				                WHERE doc.beneficiary_id = c.BeneficiaryID
				                  AND doc.document_type IN ('XRAY_CHEST', 'XRAY_CHEST_ANNOTATED')
				                  AND (doc.deleted IS NULL OR doc.deleted = 0)
				                  AND doc.created_date >= :from AND doc.created_date < :to) AS cxr_image_in_period,
				       EXISTS (SELECT 1 FROM t_clinical_assessment ra
				                WHERE ra.CaseID = c.CaseID AND ra.IsDraft = false AND ra.Deleted = false
				                  AND ra.CxrAvailable = true AND ra.SubmittedAt < :to) AS cxr_reviewed
				""" + CASE_AND_PERSON + """
				  LEFT JOIN tb_screening s ON s.id = c.LatestScreeningID
				 WHERE c.VanID IN (:camps) AND c.Deleted = false AND c.Status <> 'WITHDRAWN'
				   AND ( (c.DateListed >= :from AND c.DateListed < :to)
				         OR EXISTS (SELECT 1 FROM t_clinical_assessment pa
				                     WHERE pa.CaseID = c.CaseID AND pa.IsDraft = false AND pa.Deleted = false
				                       AND pa.SubmittedAt >= :from AND pa.SubmittedAt < :to)
				         OR EXISTS (SELECT 1 FROM tb_diagnostic_document pd
				                     WHERE pd.beneficiary_id = c.BeneficiaryID
				                       AND pd.document_type IN ('XRAY_CHEST', 'XRAY_CHEST_ANNOTATED')
				                       AND (pd.deleted IS NULL OR pd.deleted = 0)
				                       AND pd.created_date >= :from AND pd.created_date < :to) )
				""" + villageCondition, params, (rs, i) -> new DashboardCaseRow(rs.getLong("CaseID"),
				CaseStatus.valueOf(rs.getString("Status")), status(rs, "StatusBeforeReview"),
				dateTime(rs, "DateListed"), rs.getString("Gender"), date(rs, "DOB"), rs.getBoolean("pregnant"),
				rs.getBoolean("cxr_image_in_period"), rs.getBoolean("cxr_reviewed")));
	}

	/** Assessments submitted in the period, for cases of the camps. */
	public List<DashboardAssessmentRow> findSubmittedAssessments(DashboardFilter filter) {
		return jdbc.query("""
				SELECT ca.CaseID, ca.VisitNo, ca.Outcome, ca.AdviceNaat, ca.AdviceRepeatCxr,
				       ca.AdviceReferHigherCentre, ca.AdviceOtherInvestigations
				  FROM t_clinical_assessment ca
				  JOIN t_clinical_assessment_case c ON c.CaseID = ca.CaseID
				 WHERE c.VanID IN (:camps) AND c.Deleted = false AND c.Status <> 'WITHDRAWN'
				   AND ca.IsDraft = false AND ca.Deleted = false
				   AND ca.SubmittedAt >= :from AND ca.SubmittedAt < :to
				""", params(filter), (rs, i) -> new DashboardAssessmentRow(rs.getLong("CaseID"),
				rs.getInt("VisitNo"), outcome(rs.getString("Outcome")), rs.getBoolean("AdviceNaat"),
				rs.getBoolean("AdviceRepeatCxr"), rs.getBoolean("AdviceReferHigherCentre"),
				rs.getBoolean("AdviceOtherInvestigations")));
	}

	/** The villages of the beneficiaries listed in the camps, by name, for the village filter. */
	public List<VillageResponse> findVillages(List<Integer> camps) {
		return jdbc.query("""
				SELECT DISTINCT
				       CASE WHEN a.CurrVillageId IS NOT NULL THEN a.CurrVillageId ELSE a.PermVillageId END AS village_id,
				       CASE WHEN a.CurrVillageId IS NOT NULL THEN a.CurrVillage ELSE a.PermVillage END AS village_name
				""" + CASE_AND_PERSON + """
				 WHERE c.VanID IN (:camps) AND c.Deleted = false AND c.Status <> 'WITHDRAWN'
				   AND (a.CurrVillageId IS NOT NULL OR a.PermVillageId IS NOT NULL)
				 ORDER BY village_name
				""", new MapSqlParameterSource("camps", camps),
				(rs, i) -> new VillageResponse(rs.getLong("village_id"), rs.getString("village_name")));
	}

	private static MapSqlParameterSource params(DashboardFilter filter) {
		return new MapSqlParameterSource("camps", filter.getCamps()).addValue("from", filter.getFrom())
				.addValue("to", filter.getToExclusive());
	}

	private static CaseStatus status(ResultSet rs, String column) throws SQLException {
		String value = rs.getString(column);
		return value == null ? null : CaseStatus.valueOf(value);
	}

	private static AssessmentOutcome outcome(String value) {
		return value == null ? null : AssessmentOutcome.valueOf(value);
	}

	private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toLocalDateTime();
	}

	private static LocalDate date(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toLocalDateTime().toLocalDate();
	}
}
