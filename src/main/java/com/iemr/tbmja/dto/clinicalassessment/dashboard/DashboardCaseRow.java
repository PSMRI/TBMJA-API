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
import java.time.LocalDateTime;

import com.iemr.tbmja.data.enums.CaseStatus;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One case read for the dashboard, with the person's sex, date of birth and pregnancy as read.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DashboardCaseRow {

	private Long caseID;

	private CaseStatus status;

	private CaseStatus statusBeforeReview;

	private LocalDateTime dateListed;

	private String gender;

	private LocalDate dateOfBirth;

	/** the screening the case was listed from has the key population answer "Pregnancy" */
	private boolean pregnant;

	/** the person has an X-ray image (tb_diagnostic_document) saved in the period */
	private boolean cxrImageInPeriod;

	/** a submitted assessment of the case, up to the end of the period, had the X-ray */
	private boolean cxrReviewed;
}
