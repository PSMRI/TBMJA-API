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

import jakarta.validation.constraints.NotNull;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Filters of the dashboard (PRD 1: Time Period and Village). Both dates are included.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DashboardRequest {

	@NotNull(message = "fromDate is required.")
	private LocalDate fromDate;

	@NotNull(message = "toDate is required.")
	private LocalDate toDate;

	/** one of the doctor's camps; all of them when left out */
	private Integer vanID;

	/** one village (the beneficiary's current village, else the permanent one); all when left out */
	private Long villageID;
}
