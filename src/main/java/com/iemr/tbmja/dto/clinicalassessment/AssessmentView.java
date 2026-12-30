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
package com.iemr.tbmja.dto.clinicalassessment;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One assessment of a case: the draft, or a submitted review ("Previous Visits").
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AssessmentView {

	private Long assessmentID;

	/** 1 for the first submitted review of the case, then 2, 3... (a count, not the camp visit) */
	private Integer visitNo;

	/** the camp visit this assessment is for (the beneficiary API's visitCode) */
	private Long visitCode;

	private boolean draft;

	private LocalDate assessmentDate;

	private Integer doctorUserID;

	private String doctorName;

	/** the doctor's specialisation; null when the doctor has none */
	private String specialisation;

	private Boolean cxrAvailable;

	private Boolean cxrQualityAdequate;

	/** the chest X-ray order the doctor read, as sent; null when none was sent */
	private String xrayExternalOrderID;

	private String cxrInterpretation;

	private String clinicalNotes;

	/** JSON text as sent, e.g. "[\"LUNG_OPACITIES\"]" */
	private String cxrInterpretationCategories;

	/** JSON text as sent, e.g. "{\"LUNG_OPACITIES\":[\"CONSOLIDATION\"]}" */
	private String cxrInterpretationSubOptions;

	private String cxrOtherFindings;

	private String severityGrade;

	/** JSON text as saved, e.g. "{\"CAVITARY_LESIONS\":\"Left hilum\"}" */
	private String abnormalityLocationOtherSites;

	private AssessmentOutcome outcome;

	private Set<OutcomeSubCondition> outcomeSubConditions;

	private String otherNonRespiratoryCondition;

	private boolean adviceNaat;

	private boolean adviceRepeatCxr;

	private boolean adviceReferHigherCentre;

	private boolean adviceOtherInvestigations;

	private boolean adviceNone;

	private String otherInvestigationDetails;

	private String remarks;

	/** case status the submit produced; null for a draft */
	private CaseStatus resultingStatus;

	/** null for a draft */
	private LocalDateTime submittedAt;

	/** when the draft or review was last saved */
	private LocalDateTime lastSavedAt;

	/**
	 * the markings saved with this assessment, one item per X-ray image; empty when none (versionNo null while a
	 * draft)
	 */
	private List<AnnotationVersionResponse> cxrAnnotations;

	/** pregnant when submitted (copied from the case); null on a draft */
	private Boolean pregnant;

	/** why the case was listed when submitted (copied from the case); null on a draft */
	private List<ListingReason> reasons;
}
