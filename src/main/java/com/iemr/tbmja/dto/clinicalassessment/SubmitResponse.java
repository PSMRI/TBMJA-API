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

import java.util.List;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.RetestTestType;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Result of a submit.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SubmitResponse {

	private Long caseID;

	private Long assessmentID;

	private Integer visitNo;

	/** the camp visit assessed */
	private Long visitCode;

	/** the chest X-ray order whose result now holds the doctor's reading; null when the CXR was not adequate */
	private String xrayExternalOrderID;

	/** the case's new status: COMPLETED or PENDING_RE_REVIEW */
	private CaseStatus status;

	/** tests asked of the camp by this submit (empty when none) */
	private List<RetestTestType> retestRequests;
}
