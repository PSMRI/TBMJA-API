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

	/** 6. latest outcome in the period per case; percent of cases with an outcome */
	private List<OutcomeIndicator> outcomes;

	/** 7. X-ray images reviewed out of those available */
	private CxrReviewIndicator cxrImagesReviewed;

	/** 8. cases with at least one recommended advice; percent of {@code referred} */
	private Indicator anyAdvice;

	/** 8. each advice; percent of {@code referred} */
	private List<AdviceIndicator> advice;
}
