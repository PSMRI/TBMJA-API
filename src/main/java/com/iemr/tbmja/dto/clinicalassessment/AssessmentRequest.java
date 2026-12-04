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
	 * beneficiary API). Required on submit when cxrQualityAdequate is true: the order must be a chest X-ray of this
	 * visit with a result, and the doctor's outcome is written to that result. Kept as sent in a draft.
	 */
	@Size(max = 100, message = "xrayExternalOrderID can be at most 100 characters.")
	private String xrayExternalOrderID;

	/** "Clinical interpretation of CXR"; only when the case has an X-ray */
	@Size(max = 500, message = "Clinical interpretation of CXR can be at most 500 characters.")
	private String cxrInterpretation;

	/** "Clinical Assessment Notes", 10 to 1000 characters on submit */
	@Size(max = 1000, message = "Clinical assessment notes can be at most 1000 characters.")
	private String clinicalNotes;

	/** "Assessment Outcome / Prognosis" */
	private AssessmentOutcome outcome;

	/** "Recommended Advice", only with outcome INCONCLUSIVE */
	private Set<AssessmentAdvice> advice;

	/** required with OTHER_INVESTIGATIONS */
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
}
