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
package com.iemr.tbmja.data.iemr;

import java.time.LocalDateTime;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * A beneficiary who needs, or had, a Clinical Specialist review (db_iemr.t_clinical_assessment_case).
 * Created and updated by the listing job; moved between states by the doctor's Review, Cancel and Submit.
 */
@Data
@Entity
@Table(name = "t_clinical_assessment_case")
public class ClinicalAssessmentCase {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "CaseID")
	private Long caseID;

	@Column(name = "BenRegID", nullable = false)
	private Long benRegID;

	/** AMRIT ID shown on the card. */
	@Column(name = "BeneficiaryID")
	private Long beneficiaryID;

	/** Camp the case is routed by; never changes. */
	@Column(name = "VanID", nullable = false)
	private Integer vanID;

	@Column(name = "ProviderServiceMapID")
	private Integer providerServiceMapID;

	@Column(name = "ReasonAbnormalCxr", nullable = false)
	private Boolean reasonAbnormalCxr = false;

	@Column(name = "ReasonNoCxrHighRisk", nullable = false)
	private Boolean reasonNoCxrHighRisk = false;

	@Column(name = "ReasonChild", nullable = false)
	private Boolean reasonChild = false;

	/**
	 * Reason D: a government-machine test is waiting for its result and has documents. The column name is kept from
	 * the old reason (the X-ray AI could not read the X-ray).
	 */
	@Column(name = "ReasonAiInvalidCxr", nullable = false)
	private Boolean reasonAiInvalidCxr = false;

	@Enumerated(EnumType.STRING)
	@Column(name = "XrayState")
	private XrayState xrayState;

	@Enumerated(EnumType.STRING)
	@Column(name = "NaatState")
	private NaatState naatState;

	@Column(name = "Symptomatic")
	private Boolean symptomatic;

	/** The latest TB screening has the key population answer "PREGNANCY": no repeat X-ray for her. */
	@Column(name = "IsPregnant", nullable = false)
	private Boolean isPregnant = false;

	@Column(name = "LatestScreeningID")
	private Long latestScreeningID;

	@Column(name = "LatestDiagnosticsID")
	private Long latestDiagnosticsID;

	@Column(name = "EvidenceUpdatedAt")
	private LocalDateTime evidenceUpdatedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "Status", nullable = false)
	private CaseStatus status;

	/** While IN_REVIEW: PENDING_INITIAL or PENDING_RE_REVIEW, restored on Cancel or expiry. */
	@Enumerated(EnumType.STRING)
	@Column(name = "StatusBeforeReview")
	private CaseStatus statusBeforeReview;

	@Column(name = "DateListed", nullable = false)
	private LocalDateTime dateListed;

	@Column(name = "ReReviewSince")
	private LocalDateTime reReviewSince;

	@Column(name = "NewEvidenceAt")
	private LocalDateTime newEvidenceAt;

	/** when the doctor closed the case: completed, or referred to a higher centre (REFER_HC) */
	@Column(name = "CompletedDate")
	private LocalDateTime completedDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "Outcome")
	private AssessmentOutcome outcome;

	@Column(name = "WithdrawnReason")
	private String withdrawnReason;

	/** m_user.UserID of the doctor reviewing; set only while IN_REVIEW. */
	@Column(name = "LockedBy")
	private Integer lockedBy;

	@Column(name = "LockedAt")
	private LocalDateTime lockedAt;

	@Column(name = "Deleted", nullable = false)
	private Boolean deleted = false;

	@Column(name = "CreatedBy", nullable = false, updatable = false)
	private String createdBy;

	@Column(name = "CreatedDate", insertable = false, updatable = false)
	private LocalDateTime createdDate;

	@Column(name = "ModifiedBy")
	private String modifiedBy;

	@Column(name = "LastModDate", insertable = false, updatable = false)
	private LocalDateTime lastModDate;
}
