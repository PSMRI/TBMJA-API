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
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCardRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCountsRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseListFilter;
import com.iemr.tbmja.data.enums.CaseSort;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.CaseType;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

/**
 * Read queries of the doctor's case list. Every query is limited to the camps passed
 * in, which the service takes from the doctor's linked camps. Beneficiary details are read from db_identity on
 * the same connection.
 */
@Repository
public class CaseListRepo {

	/**
	 * Case, camp, reviewing doctor and the beneficiary's newest identity mapping with details, address, phone.
	 * Details, address and contacts are found by VanSerialNo + VanID first (van-registered beneficiaries),
	 * else by their own ID; see BeneficiaryDetailsRepo#findProfile.
	 */
	/*
	 * The joins are split so a query joins only what it reads. Every join is LEFT and on a primary or unique key, so
	 * leaving out a join the query does not use never changes the rows or their number. The lookups are written as
	 * subqueries in the ON condition, which works on every MySQL 8 version.
	 * Details, address and contacts rows synced from a van are found by VanSerialNo + VanID. The row with the
	 * mapping's number as its own ID is used only when there is no van match and the same user created it and the
	 * mapping: otherwise that number is usually another person's row.
	 */

	/** The beneficiary's newest identity mapping (m). */
	static final String JOIN_MAPPING = """
			  LEFT JOIN db_identity.i_beneficiarymapping m
			         ON m.BenMapId = (SELECT MAX(m2.BenMapId) FROM db_identity.i_beneficiarymapping m2
			                           WHERE m2.BenRegId = c.BenRegID AND m2.Deleted = false)
			""";

	/** The beneficiary's details (d); needs {@link #JOIN_MAPPING}. */
	static final String JOIN_DETAILS = """
			  LEFT JOIN db_identity.i_beneficiarydetails d
			         ON d.BeneficiaryDetailsId = COALESCE(
			              (SELECT MAX(x.BeneficiaryDetailsId) FROM db_identity.i_beneficiarydetails x
			                WHERE x.VanSerialNo = m.BenDetailsId AND x.VanID = m.VanID),
			              (SELECT y.BeneficiaryDetailsId FROM db_identity.i_beneficiarydetails y
			                WHERE y.BeneficiaryDetailsId = m.BenDetailsId AND y.CreatedBy = m.CreatedBy))
			""";

	/** The beneficiary's address (a); needs {@link #JOIN_MAPPING}. */
	static final String JOIN_ADDRESS = """
			  LEFT JOIN db_identity.i_beneficiaryaddress a
			         ON a.BenAddressID = COALESCE(
			              (SELECT MAX(x.BenAddressID) FROM db_identity.i_beneficiaryaddress x
			                WHERE x.VanSerialNo = m.BenAddressId AND x.VanID = m.VanID),
			              (SELECT y.BenAddressID FROM db_identity.i_beneficiaryaddress y
			                WHERE y.BenAddressID = m.BenAddressId AND y.CreatedBy = m.CreatedBy))
			""";

	private static final String JOIN_CONTACTS = """
			  LEFT JOIN db_identity.i_beneficiarycontacts ct
			         ON ct.BenContactsID = COALESCE(
			              (SELECT MAX(x.BenContactsID) FROM db_identity.i_beneficiarycontacts x
			                WHERE x.VanSerialNo = m.BenContactsId AND x.VanID = m.VanID),
			              (SELECT y.BenContactsID FROM db_identity.i_beneficiarycontacts y
			                WHERE y.BenContactsID = m.BenContactsId AND y.CreatedBy = m.CreatedBy))
			""";

	private static final String JOIN_REGISTRATION = """
			  LEFT JOIN db_identity.m_beneficiaryregidmapping rm ON rm.BenRegId = c.BenRegID
			""";

	/** Everything a case card shows, joined to the case c. */
	private static final String CARD_JOINS = """
			  LEFT JOIN m_van v ON v.VanID = c.VanID
			  LEFT JOIN m_user u ON u.UserID = c.LockedBy
			""" + JOIN_MAPPING + JOIN_DETAILS + JOIN_ADDRESS + JOIN_CONTACTS + JOIN_REGISTRATION;

	private static final String FROM = " FROM t_clinical_assessment_case c\n" + CARD_JOINS;

	private final NamedParameterJdbcTemplate jdbc;

	public CaseListRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Counts per tab for the camps. A case in review counts in the type it had before Review.
	 *
	 * @param aiInvalidCxr true: only cases of reason D; false: only cases of rules A, B, C; null: all
	 */
	public CaseCountsRow countCases(Collection<Integer> camps, Boolean aiInvalidCxr) {
		return jdbc.queryForObject("""
				SELECT
				  COALESCE(SUM(c.Status = 'PENDING_INITIAL'
				      OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_INITIAL')), 0) AS pending_initial,
				  COALESCE(SUM(c.Status = 'PENDING_RE_REVIEW'
				      OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_RE_REVIEW')), 0) AS pending_re_review,
				  COALESCE(SUM((c.Status = 'PENDING_RE_REVIEW'
				      OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_RE_REVIEW'))
				      AND c.NewEvidenceAt IS NOT NULL), 0) AS re_review_new_evidence,
				  COALESCE(SUM(c.Status = 'IN_REVIEW'), 0) AS in_review,
				  COALESCE(SUM(c.Status = 'COMPLETED'), 0) AS completed,
				  COALESCE(SUM(c.Status = 'REFER_HC'), 0) AS refer_hc
				  FROM t_clinical_assessment_case c
				 WHERE c.VanID IN (:camps) AND c.Deleted = false
				""" + aiInvalidCondition(aiInvalidCxr), Map.of("camps", camps), (rs, i) -> new CaseCountsRow(rs.getLong("pending_initial"),
				rs.getLong("pending_re_review"), rs.getLong("re_review_new_evidence"), rs.getLong("in_review"),
				rs.getLong("completed"), rs.getLong("refer_hc")));
	}

	/** The card of one case (any status), or empty when it does not exist or is deleted. */
	public Optional<CaseCardRow> findCard(Long caseID) {
		return jdbc.query("""
				SELECT c.CaseID, c.Status, c.StatusBeforeReview, c.DateListed, c.ReReviewSince, c.NewEvidenceAt,
				       c.VanID, v.VanName, c.ReasonAbnormalCxr, c.ReasonNoCxrHighRisk, c.ReasonChild,
				       c.ReasonAiInvalidCxr,
				       c.XrayState, c.NaatState, c.Symptomatic, c.IsPregnant, c.LockedBy, c.LockedAt,
				       TRIM(CONCAT_WS(' ', u.FirstName, u.LastName)) AS LockedByName,
				       c.BenRegID, COALESCE(c.BeneficiaryID, rm.BeneficiaryID) AS BeneficiaryID, d.nikshayId,
				       d.FirstName, d.MiddleName, d.LastName, d.Gender, d.DOB, d.FatherName, d.SpouseName,
				       ct.PreferredPhoneNum, ct.PhoneNum1, a.CurrVillage, a.PermVillage, d.residentialArea
				""" + FROM + " WHERE c.CaseID = :caseID AND c.Deleted = false",
				Map.of("caseID", caseID), CaseListRepo::toRow).stream().findFirst();
	}

	/** Number of cases matching the filter, for paging. */
	public long countPage(CaseListFilter filter) {
		MapSqlParameterSource params = new MapSqlParameterSource();
		Long total = jdbc.queryForObject("SELECT COUNT(*) FROM t_clinical_assessment_case c\n"
				+ filterJoins(filter, false) + where(filter, params), params, Long.class);
		return total == null ? 0 : total;
	}

	/**
	 * One page of cases matching the filter. Without a search, the page's case IDs are chosen first (joining only
	 * what the sort needs) and the card's joins then run for those rows only, not for every case of the camps. A
	 * search already joins the beneficiary's details for every case, so it stays one query.
	 */
	public List<CaseCardRow> findPage(CaseListFilter filter) {
		MapSqlParameterSource params = new MapSqlParameterSource();
		String from;
		if (filter.getSearch() != null) {
			from = FROM + where(filter, params) + orderBy(filter) + " LIMIT :size OFFSET :offset";
		} else {
			from = " FROM (SELECT c.CaseID FROM t_clinical_assessment_case c\n" + filterJoins(filter, true)
					+ where(filter, params) + orderBy(filter) + " LIMIT :size OFFSET :offset) pg\n"
					+ " JOIN t_clinical_assessment_case c ON c.CaseID = pg.CaseID\n" + CARD_JOINS + orderBy(filter);
		}
		String sql = """
				SELECT c.CaseID, c.Status, c.StatusBeforeReview, c.DateListed, c.ReReviewSince, c.NewEvidenceAt,
				       c.VanID, v.VanName, c.ReasonAbnormalCxr, c.ReasonNoCxrHighRisk, c.ReasonChild,
				       c.ReasonAiInvalidCxr,
				       c.XrayState, c.NaatState, c.Symptomatic, c.IsPregnant, c.LockedBy, c.LockedAt,
				       TRIM(CONCAT_WS(' ', u.FirstName, u.LastName)) AS LockedByName,
				       c.BenRegID, COALESCE(c.BeneficiaryID, rm.BeneficiaryID) AS BeneficiaryID, d.nikshayId,
				       d.FirstName, d.MiddleName, d.LastName, d.Gender, d.DOB, d.FatherName, d.SpouseName,
				       ct.PreferredPhoneNum, ct.PhoneNum1, a.CurrVillage, a.PermVillage, d.residentialArea
				""" + from;
		params.addValue("size", filter.getSize());
		params.addValue("offset", (long) filter.getPage() * filter.getSize());
		return jdbc.query(sql, params, CaseListRepo::toRow);
	}

	/**
	 * The joins the search reads (d, and rm for the AMRIT ID search), and with {@code sorted} the ones the sort reads;
	 * none for a plain list or count.
	 */
	private static String filterJoins(CaseListFilter filter, boolean sorted) {
		if (filter.getSearch() != null) {
			return JOIN_MAPPING + JOIN_DETAILS + JOIN_REGISTRATION;
		}
		if (sorted && filter.getSort() == CaseSort.NAME_AZ) {
			return JOIN_MAPPING + JOIN_DETAILS;
		}
		return "";
	}

	/**
	 * Camps, then the tab (and type), then the reason D filter, then the search. A case in review shows in Pending
	 * under the type it had before Review.
	 */
	private static String where(CaseListFilter filter, MapSqlParameterSource params) {
		params.addValue("camps", filter.getCamps());
		StringBuilder where = new StringBuilder(" WHERE c.VanID IN (:camps) AND c.Deleted = false");

		if (filter.getTab() == CaseTab.COMPLETED) {
			where.append(" AND c.Status = 'COMPLETED'");
		} else if (filter.getTab() == CaseTab.REFER_HC) {
			where.append(" AND c.Status = 'REFER_HC'");
		} else if (filter.getType() == CaseType.INITIAL) {
			where.append(" AND (c.Status = 'PENDING_INITIAL'"
					+ " OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_INITIAL'))");
		} else if (filter.getType() == CaseType.RE_REVIEW) {
			where.append(" AND (c.Status = 'PENDING_RE_REVIEW'"
					+ " OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_RE_REVIEW'))");
		} else {
			where.append(" AND c.Status IN ('PENDING_INITIAL', 'PENDING_RE_REVIEW', 'IN_REVIEW')");
		}

		where.append(aiInvalidCondition(filter.getAiInvalidCxr()));

		if (filter.getSearch() != null) {
			params.addValue("searchText", filter.getSearch());
			params.addValue("searchName", "%" + filter.getSearch() + "%");
			where.append(" AND (d.nikshayId = :searchText"
					+ " OR CONCAT_WS(' ', d.FirstName, d.MiddleName, d.LastName) LIKE :searchName");
			if (filter.getSearch().matches("\\d{1,18}")) {
				params.addValue("searchNumber", Long.parseLong(filter.getSearch()));
				where.append(" OR COALESCE(c.BeneficiaryID, rm.BeneficiaryID) = :searchNumber");
			}
			where.append(")");
		}
		return where.toString();
	}

	/**
	 * The tab of reason D (government-machine test awaiting its result), or the tab of the other rules (A, B, C);
	 * empty for all cases. A child with reason D has both, so is in both tabs. Used by the counts and the list alike.
	 */
	private static String aiInvalidCondition(Boolean aiInvalidCxr) {
		if (Boolean.TRUE.equals(aiInvalidCxr)) {
			return " AND c.ReasonAiInvalidCxr = true";
		}
		if (Boolean.FALSE.equals(aiInvalidCxr)) {
			return " AND (c.ReasonAbnormalCxr = true OR c.ReasonNoCxrHighRisk = true OR c.ReasonChild = true)";
		}
		return "";
	}

	private static String orderBy(CaseListFilter filter) {
		return switch (filter.getSort()) {
		case DATE_LISTED_OLDEST -> " ORDER BY c.DateListed ASC, c.CaseID ASC";
		case DATE_LISTED_NEWEST -> " ORDER BY c.DateListed DESC, c.CaseID DESC";
		case NAME_AZ -> " ORDER BY d.FirstName ASC, d.LastName ASC, c.CaseID ASC";
		};
	}

	private static CaseCardRow toRow(ResultSet rs, int rowNum) throws SQLException {
		LocalDateTime dob = dateTime(rs, "DOB");
		return new CaseCardRow(rs.getLong("CaseID"), status(rs.getString("Status")),
				status(rs.getString("StatusBeforeReview")), dateTime(rs, "DateListed"), dateTime(rs, "ReReviewSince"),
				dateTime(rs, "NewEvidenceAt"), integer(rs, "VanID"), rs.getString("VanName"),
				rs.getBoolean("ReasonAbnormalCxr"), rs.getBoolean("ReasonNoCxrHighRisk"), rs.getBoolean("ReasonChild"),
				rs.getBoolean("ReasonAiInvalidCxr"),
				rs.getString("XrayState") == null ? null : XrayState.valueOf(rs.getString("XrayState")),
				rs.getString("NaatState") == null ? null : NaatState.valueOf(rs.getString("NaatState")),
				bool(rs, "Symptomatic"), rs.getBoolean("IsPregnant"), integer(rs, "LockedBy"),
				rs.getString("LockedByName"), dateTime(rs, "LockedAt"),
				rs.getLong("BenRegID"), longValue(rs, "BeneficiaryID"), rs.getString("nikshayId"),
				rs.getString("FirstName"), rs.getString("MiddleName"), rs.getString("LastName"),
				rs.getString("Gender"), dob == null ? null : dob.toLocalDate(), rs.getString("FatherName"),
				rs.getString("SpouseName"), rs.getString("PreferredPhoneNum"), rs.getString("PhoneNum1"),
				rs.getString("CurrVillage"), rs.getString("PermVillage"), rs.getString("residentialArea"));
	}

	private static CaseStatus status(String value) {
		return value == null ? null : CaseStatus.valueOf(value);
	}

	private static Integer integer(ResultSet rs, String column) throws SQLException {
		int value = rs.getInt(column);
		return rs.wasNull() ? null : value;
	}

	private static Long longValue(ResultSet rs, String column) throws SQLException {
		long value = rs.getLong(column);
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
