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
package com.iemr.tbmja.dto.clinicalassessment.dashboard;

import com.iemr.tbmja.data.enums.AssessmentOutcome;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One assessment submitted in the dashboard period, with its outcome, advice and X-ray findings. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DashboardAssessmentRow {

	private Long caseID;

	private Integer visitNo;

	private AssessmentOutcome outcome;

	private boolean adviceNaat;

	private boolean adviceRepeatCxr;

	private boolean adviceReferHigherCentre;

	private boolean adviceOtherInvestigations;

	private boolean adviceNone;

	/** JSON text of the chosen CXR interpretation categories as saved, e.g. ["LUNG_OPACITIES"]; null if none */
	private String cxrInterpretationCategories;

	/** free text as entered; null if none */
	private String severityGrade;
}
