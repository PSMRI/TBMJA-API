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

import java.time.LocalDate;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * PRD 1 "Dashboard: Clinical Assessment Indicators" for the doctor's camps. Indicator 5 is not in the PRD.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DashboardResponse {

	private LocalDate fromDate;

	private LocalDate toDate;

	private Integer vanID;

	private Long villageID;

	/** 1. cases listed in the period (withdrawn cases left out) */
	private Indicator referred;

	/** 2. cases with an assessment submitted in the period; percent of {@code referred} */
	private Indicator assessed;

	/** 3. cases listed in the period still waiting for their first assessment */
	private Indicator pendingInitial;

	/** 4. cases listed in the period waiting for re-review */
	private Indicator pendingReReview;

	/**
	 * 6. Assessment outcome: the 7 new outcomes, from each case's latest assessment in the period with one of them;
	 * percent of cases with a new outcome. Sex and age only.
	 */
	private List<OutcomeIndicator> outcomes;

	/**
	 * CXR Assessment result: the old form's 4 outcomes (the CXR Assessment tab), from each case's latest assessment in
	 * the period with one of them; percent of cases with one. Sex and age only.
	 */
	private List<OutcomeIndicator> cxrAssessmentResults;

	/**
	 * Chest X-ray abnormalities: each category, from each case's latest assessment in the period with categories
	 * (a case counts once per category); percent of cases with categories. Sex and age only.
	 */
	private List<CxrAbnormalityIndicator> cxrAbnormalities;

	/**
	 * Severity grade of X-rays: each grade as entered, from each case's latest assessment in the period with a grade,
	 * most cases first; percent of cases with a grade. Sex and age only.
	 */
	private List<SeverityGradeIndicator> severityGrades;

	/** 7. X-ray images reviewed out of those available */
	private CxrReviewIndicator cxrImagesReviewed;

	/** 8. cases with at least one recommended advice (None does not count); percent of {@code referred} */
	private Indicator anyAdvice;

	/** 8. each advice; percent of {@code referred} */
	private List<AdviceIndicator> advice;
}
