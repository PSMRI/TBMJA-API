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

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Everything Stop TB holds about the beneficiary of a case, for the case screen. Every list is newest first
 * and empty when there is no record.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class BeneficiaryDetailsResponse {

	private Long caseID;

	/**
	 * The visit the visit-based lists are for: the one the UI asked for, else the newest TB screening's visit; null
	 * when the beneficiary has no screening with a visit code (then those lists are empty)
	 */
	private Long visitCode;

	/**
	 * true only for the doctor who holds the case's review (Review button); the same as {@code draftEditable} of the
	 * case screen. Everyone else sees the case read-only.
	 */
	private boolean draftEditable;

	/** all the beneficiary's visits (from their TB screenings), newest first, whatever visit is shown: the picker */
	private List<VisitSummary> visits;

	private ProfileDetails profile;

	private List<ScreeningDetails> screenings;

	private List<GeneralExaminationDetails> generalExaminations;

	private List<VitalsDetails> vitals;

	private List<AnthropometryDetails> anthropometry;

	private List<OpdVisitDetails> opdVisits;

	private List<OpdNoteDetails> opdNotes;

	private List<DeviceOrderDetails> deviceOrders;

	private List<TbSuspectedDetails> tbSuspected;

	private List<TbConfirmedDetails> tbConfirmed;
}
