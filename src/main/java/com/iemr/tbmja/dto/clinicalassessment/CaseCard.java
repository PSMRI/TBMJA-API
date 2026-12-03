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

import java.time.LocalDateTime;
import java.util.List;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestTestType;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One case on the list (PRD 1 beneficiary card).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseCard {

	private Long caseID;

	private CaseStatus status;

	private LocalDateTime dateListed;

	/** Pending only: days since listed, or since Re-review started; null for Completed */
	private Long daysWaiting;

	private CampResponse camp;

	private List<ListingReason> reasons;

	/** Re-review only: a new result arrived after the last submitted assessment */
	private boolean newEvidence;

	/** tests the doctor asked the camp to repeat that are not done yet */
	private List<RetestTestType> openRetests;

	private InReviewInfo inReview;

	private BeneficiaryCard beneficiary;

	private Indicators indicators;

	/** the latest TB screening has the key population answer "PREGNANCY" */
	private boolean pregnant;

	/**
	 * false for a pregnant woman or a child aged 3 to 13: the CXR cannot be marked adequate, and "not adequate"
	 * completes the case without a repeat X-ray
	 */
	private boolean xrayRetestAllowed;

	/** PREGNANT or CHILD when {@code xrayRetestAllowed} is false; null otherwise */
	private NoXrayRetestReason noXrayRetestReason;
}
