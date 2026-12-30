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
package com.iemr.tbmja.dto.clinicalassessment.caselist;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One case of a list page with the camp, the reviewing doctor and the beneficiary details, as read. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseCardRow {

	private Long caseID;

	private CaseStatus status;

	private CaseStatus statusBeforeReview;

	private LocalDateTime dateListed;

	private LocalDateTime reReviewSince;

	private LocalDateTime newEvidenceAt;

	private Integer vanID;

	private String vanName;

	private boolean reasonAbnormalCxr;

	private boolean reasonNoCxrHighRisk;

	private boolean reasonChild;

	/** reason D: a government-machine test is waiting for its result and has documents (name kept from the old reason) */
	private boolean reasonAiInvalidCxr;

	private XrayState xrayState;

	private NaatState naatState;

	private Boolean symptomatic;

	private boolean pregnant;

	private Integer lockedBy;

	private String lockedByName;

	private LocalDateTime lockedAt;

	private Long benRegID;

	private Long beneficiaryID;

	private String nikshayID;

	private String firstName;

	private String middleName;

	private String lastName;

	private String gender;

	private LocalDate dateOfBirth;

	private String fatherName;

	private String spouseName;

	private String preferredPhone;

	private String phone1;

	private String currentVillage;

	private String permanentVillage;

	private String residentialArea;
}
