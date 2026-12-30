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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;

import com.iemr.tbmja.data.converter.OutcomeSubConditionsConverter;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * One doctor review of a case (db_iemr.t_clinical_assessment): the single draft, or a submitted review.
 * Submitted rows are never changed; they are the "Previous Visits" of the case. Down-synced to the camp.
 */
@Data
@Entity
@Table(name = "t_clinical_assessment")
public class ClinicalAssessment {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "AssessmentID")
	private Long assessmentID;

	@Column(name = "CaseID", nullable = false)
	private Long caseID;

	@Column(name = "BenRegID", nullable = false)
	private Long benRegID;

	@Column(name = "VanID", nullable = false)
	private Integer vanID;

	/** 1 for the first submitted review of the case, then 2, 3... */
	@Column(name = "VisitNo", nullable = false)
	private Integer visitNo;

	/** the camp visit the doctor assessed (the beneficiary API's visitCode); not the same as visitNo */
	@Column(name = "VisitCode")
	private Long visitCode;

	@Column(name = "IsDraft", nullable = false)
	private Boolean isDraft = true;

	@Column(name = "AssessmentDate", nullable = false)
	private LocalDate assessmentDate;

	@Column(name = "DoctorUserID", nullable = false)
	private Integer doctorUserID;

	@Column(name = "DoctorName", nullable = false)
	private String doctorName;

	/** The doctor's specialisation (m_user.Specialisation) at save; null when the doctor has none. */
	@Column(name = "Specialisation")
	private String specialisation;

	@Column(name = "CxrAvailable", nullable = false)
	private Boolean cxrAvailable;

	@Column(name = "CxrQualityAdequate")
	private Boolean cxrQualityAdequate;

	/** external order ID of the chest X-ray order the doctor read, as sent by the UI (not checked) */
	@Column(name = "XrayExternalOrderID")
	private String xrayExternalOrderID;

	@Column(name = "CxrInterpretation")
	private String cxrInterpretation;

	@Column(name = "ClinicalNotes")
	private String clinicalNotes;

	/** JSON array of category codes as sent, e.g. ["LUNG_OPACITIES","OTHER_FINDINGS"] (codes checked) */
	@Column(name = "CxrInterpretationCategories")
	private String cxrInterpretationCategories;

	/** JSON object of category code to sub-option codes as sent, e.g. {"LUNG_OPACITIES":["CONSOLIDATION"]} */
	@Column(name = "CxrInterpretationSubOptions")
	private String cxrInterpretationSubOptions;

	@Column(name = "CxrOtherFindings")
	private String cxrOtherFindings;

	@Column(name = "SeverityGrade")
	private String severityGrade;

	/** JSON object of category code to its "Other sites" text, e.g. {"CAVITARY_LESIONS":"Left hilum"} */
	@Column(name = "AbnormalityLocationOtherSites")
	private String abnormalityLocationOtherSites;

	@Enumerated(EnumType.STRING)
	@Column(name = "Outcome")
	private AssessmentOutcome outcome;

	/** saved as a JSON array of codes, e.g. ["EPTB_PLEURAL","EPTB_CNS"] */
	@Convert(converter = OutcomeSubConditionsConverter.class)
	@Column(name = "OutcomeSubConditions")
	private Set<OutcomeSubCondition> outcomeSubConditions;

	@Column(name = "OtherNonRespiratoryCondition")
	private String otherNonRespiratoryCondition;

	@Column(name = "AdviceNaat", nullable = false)
	private Boolean adviceNaat = false;

	@Column(name = "AdviceRepeatCxr", nullable = false)
	private Boolean adviceRepeatCxr = false;

	@Column(name = "AdviceReferHigherCentre", nullable = false)
	private Boolean adviceReferHigherCentre = false;

	@Column(name = "AdviceOtherInvestigations", nullable = false)
	private Boolean adviceOtherInvestigations = false;

	/** the doctor chose "None" as advice (not the same as leaving the advice empty) */
	@Column(name = "AdviceNone", nullable = false)
	private Boolean adviceNone = false;

	@Column(name = "OtherInvestigationDetails")
	private String otherInvestigationDetails;

	@Column(name = "Remarks")
	private String remarks;

	/** Case status this submit produced. */
	@Enumerated(EnumType.STRING)
	@Column(name = "ResultingStatus")
	private CaseStatus resultingStatus;

	/** Copied from the case at submit. */
	@Column(name = "IsPregnant", nullable = false)
	private Boolean isPregnant = false;

	/** The case's listing reasons at submit (A, B, C, D), so each assessment keeps why the case was listed. */
	@Column(name = "ReasonAbnormalCxr", nullable = false)
	private Boolean reasonAbnormalCxr = false;

	@Column(name = "ReasonNoCxrHighRisk", nullable = false)
	private Boolean reasonNoCxrHighRisk = false;

	@Column(name = "ReasonChild", nullable = false)
	private Boolean reasonChild = false;

	@Column(name = "ReasonAiInvalidCxr", nullable = false)
	private Boolean reasonAiInvalidCxr = false;

	@Column(name = "SubmittedAt")
	private LocalDateTime submittedAt;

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

	/**
	 * D draft (kept on central, never sent), N never sent, P delivered, U update pending, F conflict. Set by
	 * {@code AssessmentService}: D on draft save, N on submit.
	 */
	@Column(name = "DownSynced")
	private String downSynced;

	@Column(name = "DownSyncDate", insertable = false)
	private LocalDateTime downSyncDate;

	@Column(name = "DownSyncFailureReason", insertable = false)
	private String downSyncFailureReason;
}
