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

import com.iemr.tbmja.data.enums.CaseSort;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.CaseType;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One page of the case list.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseListRequest {

	/** PENDING, COMPLETED or REFER_HC (referred to a higher centre) */
	@NotNull(message = "tab is required (PENDING, COMPLETED or REFER_HC).")
	private CaseTab tab;

	/** Pending only: INITIAL, RE_REVIEW, or null for both; ignored for COMPLETED and REFER_HC */
	private CaseType type;

	/** null: oldest first for Pending, newest first for Completed */
	private CaseSort sort;

	/** one of the doctor's camps, or null for all of them */
	private Integer vanID;

	/**
	 * true: only cases listed because a government-machine test is waiting for its result and has documents (reason
	 * D; the name is kept from the old AI-invalid reason); false: only cases listed for the other rules (A, B or C);
	 * null: all. A child with reason D is in both.
	 */
	private Boolean aiInvalidCxr;

	/** Beneficiary ID, Ni-kshay ID or part of the name */
	@Size(max = 100, message = "search can be at most 100 characters.")
	private String search;

	/** 0-based; null means 0 */
	@Min(value = 0, message = "page must be 0 or more.")
	private Integer page;

	/** 1 to 100; null means the default (20) */
	@Min(value = 1, message = "size must be between 1 and 100.")
	@Max(value = 100, message = "size must be between 1 and 100.")
	private Integer size;
}
