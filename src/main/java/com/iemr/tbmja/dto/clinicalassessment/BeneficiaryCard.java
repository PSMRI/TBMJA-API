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

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Beneficiary part of the case card.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BeneficiaryCard {

	private Long benRegID;

	private Long beneficiaryID;

	private String nikshayID;

	private String fullName;

	/** full years from the date of birth; null when unknown */
	private Integer age;

	private String gender;

	/** father's name, else spouse's name */
	private String relativeName;

	/** "Father", "Husband" or "Spouse" */
	private String relation;

	/** preferred number, else the first number; null when missing or the 9999999999 placeholder */
	private String phone;

	/** current village, else permanent village */
	private String village;

	/** residential area, e.g. "Tribal-NPVTG" */
	private String areaType;
}
