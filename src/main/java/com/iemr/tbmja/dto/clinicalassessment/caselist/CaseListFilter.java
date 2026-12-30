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

import java.util.List;

import com.iemr.tbmja.data.enums.CaseSort;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.CaseType;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What one page of the case list asks for. {@code camps} always comes from the doctor's linked camps, never
 * from the client.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseListFilter {

	private List<Integer> camps;

	private CaseTab tab;

	private CaseType type;

	/**
	 * true: only cases listed for a government-machine test awaiting its result (reason D); false: only cases listed
	 * for the other rules (A, B or C); null: all
	 */
	private Boolean aiInvalidCxr;

	/** Beneficiary ID, Ni-kshay ID or part of the name; null for no search */
	private String search;

	private CaseSort sort;

	private int page;

	private int size;
}
