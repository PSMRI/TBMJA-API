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
import java.util.List;
import java.util.Set;

import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;
import com.iemr.tbmja.dto.clinicalassessment.annotation.CxrAnnotationRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The assessment form (PRD 1, "C. Clinical Assessment Form"), for both draft save and submit. A draft may be
 * partly filled; submit checks the form rules.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AssessmentRequest {

	/** the camp visit being assessed: the visitCode the beneficiary API showed; required on draft and submit */
	@NotNull(message = "visitCode is required.")
	private Long visitCode;

	/** not after today, not before the latest screening / X-ray / NAAT; today when left out in a draft */
	private LocalDate assessmentDate;

	/** "Is the Quality of CXR adequate"; only when the case has an X-ray */
	private Boolean cxrQualityAdequate;

	/**
	 * The external order ID of the chest X-ray order the doctor read (deviceOrders[].externalOrderID of the
	 * beneficiary API). Optional and not checked: saved on the assessment as sent, in a draft and on submit.
	 */
	@Size(max = 100, message = "xrayExternalOrderID can be at most 100 characters.")
	private String xrayExternalOrderID;

	/** "Clinical interpretation of CXR" (old form); only when the case has an X-ray */
	@Size(max = 500, message = "Clinical interpretation of CXR can be at most 500 characters.")
	private String cxrInterpretation;

	/** "Clinical Assessment Notes" (old form), 10 to 1000 characters on submit */
	@Size(max = 1000, message = "Clinical assessment notes can be at most 1000 characters.")
	private String clinicalNotes;

	/** "Assessment Outcome / Prognosis": the old form's four values or the new form's options */
	private AssessmentOutcome outcome;

	/**
	 * "Recommended Advice". NAAT, Repeat CXR or Other investigations send the case to Re-review whatever the outcome;
	 * Refer to higher centre gives REFER_HC; None (or nothing) leaves it to the outcome.
	 */
	private Set<AssessmentAdvice> advice;

	/** required on submit with OTHER_INVESTIGATIONS */
	@Size(max = 200, message = "Other investigation details can be at most 200 characters.")
	private String otherInvestigationDetails;

	/** "Remarks / Notes" */
	@Size(max = 200, message = "Remarks can be at most 200 characters.")
	private String remarks;

	/**
	 * The markings on the X-ray images, one item per image. Left out: a draft keeps the markings it had, and submit
	 * uses the draft's. Sent: it is the full set; it replaces all the draft's markings (an image left out, or sent
	 * with an empty annotations list, has no markings any more; an empty list removes them all).
	 */
	@Size(max = 20, message = "Markings can be saved on at most 20 X-ray images.")
	private List<@Valid @NotNull(message = "A cxrAnnotations item cannot be empty.")
			CxrAnnotationRequest> cxrAnnotations;

	/**
	 * New form: the chosen CXR interpretation categories, as JSON text of an array of category codes, e.g.
	 * "[\"LUNG_VOLUME_CHANGES\",\"CAVITARY_LESIONS\"]". Every code is checked; saved as sent.
	 */
	@Size(max = 2000, message = "cxrInterpretationCategories can be at most 2000 characters.")
	private String cxrInterpretationCategories;

	/**
	 * New form: sub-options of the chosen categories, optional, as JSON text of an object of category code to its
	 * sub-option codes, e.g. "{\"CAVITARY_LESIONS\":[\"SINGLE_CAVITY\"]}". Every code is checked and must belong to
	 * its category; on submit each category must also be chosen. Saved as sent.
	 * <p>
	 * The key "abnormalityLocation" holds the "Location of Abnormality" of each category, optional, several each:
	 * an object of category code to location codes, e.g.
	 * "{\"CAVITARY_LESIONS\":[\"SINGLE_CAVITY\"],\"abnormalityLocation\":{\"CAVITARY_LESIONS\":[\"LEFT_UPPER_ZONE\"]}}".
	 * The same checks apply.
	 */
	@Size(max = 5000, message = "cxrInterpretationSubOptions can be at most 5000 characters.")
	private String cxrInterpretationSubOptions;

	/** New form: "Severity Grade", free text as sent */
	@Size(max = 1000, message = "Severity grade can be at most 1000 characters.")
	private String severityGrade;

	/**
	 * New form: the "Other sites" text of each category, as JSON text of an object of category code to its text,
	 * e.g. "{\"CAVITARY_LESIONS\":\"Left hilum\"}", at most 500 characters each. On submit each category with
	 * OTHER_SITES among its locations needs its text; the texts of other categories are dropped.
	 */
	@Size(max = 6000, message = "abnormalityLocationOtherSites can be at most 6000 characters.")
	private String abnormalityLocationOtherSites;

	/**
	 * New form: sub-conditions of the outcome, several may be chosen. On submit EPTB and OTHER_RESPIRATORY need at
	 * least one of their own; no other outcome may have any.
	 */
	private Set<@NotNull(message = "An outcomeSubConditions item cannot be empty.") OutcomeSubCondition> outcomeSubConditions;

	/**
	 * New form: "Other non-respiratory condition" text, for outcome OTHER_NON_RESPIRATORY only. 10 to 1000 characters
	 * on submit; dropped with any other outcome.
	 */
	@Size(max = 1000, message = "Other non-respiratory condition can be at most 1000 characters.")
	private String otherNonRespiratoryCondition;

	/** New form: the "Other findings" text, optional; kept only when OTHER_FINDINGS is chosen */
	@Size(max = 1000, message = "Other findings can be at most 1000 characters.")
	private String cxrOtherFindings;
}
