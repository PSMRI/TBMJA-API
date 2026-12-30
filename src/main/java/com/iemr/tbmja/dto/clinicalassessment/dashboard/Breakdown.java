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

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * An indicator split by sex, by age (at the date the case was listed) and, where the PRD asks for it, pregnancy.
 * Sex and age each add up to the indicator's total.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Breakdown {

	private Count male;

	private Count female;

	private Count transgender;

	private Count sexUnknown;

	/** under 3 years */
	private Count underThree;

	/** 3 to 14 years */
	private Count children;

	private Count adults;

	private Count elderly;

	private Count ageUnknown;

	/** pregnant women; null for indicators without a pregnancy breakdown */
	private Count pregnant;
}
