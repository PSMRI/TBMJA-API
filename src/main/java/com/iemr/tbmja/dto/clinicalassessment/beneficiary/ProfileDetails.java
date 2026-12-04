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
package com.iemr.tbmja.dto.clinicalassessment.beneficiary;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Registration details of the beneficiary (db_identity). {@code age} is in full years from the date of birth.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileDetails {

	private Long benRegID;

	private Long beneficiaryID;

	private String nikshayID;

	private String title;

	private String firstName;

	private String middleName;

	private String lastName;

	private String fullName;

	private String gender;

	private LocalDate dateOfBirth;

	private Integer age;

	private String maritalStatus;

	private String fatherName;

	private String motherName;

	private String spouseName;

	private String headOfFamilyRelation;

	private String education;

	private String occupation;

	private String religion;

	private String community;

	private String residentialArea;

	private String preferredPhone;

	private List<String> otherPhones;

	private String email;

	private AddressDetails currentAddress;

	private AddressDetails permanentAddress;

	private LocalDateTime registeredOn;
}
