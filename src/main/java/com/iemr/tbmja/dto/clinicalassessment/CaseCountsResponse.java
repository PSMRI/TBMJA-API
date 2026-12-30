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
 * Numbers on the tabs of the case list. {@code pending} = {@code pendingInitial} + {@code pendingReReview};
 * cases in review are inside those and also counted in {@code inReview}.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CaseCountsResponse {

	private long total;

	private long pending;

	private long pendingInitial;

	private long pendingReReview;

	private long reReviewWithNewEvidence;

	private long inReview;

	private long completed;

	/** referred to a higher centre (REFER_HC tab) */
	private long referHc;
}
