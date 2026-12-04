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
package com.iemr.tbmja.dto.clinicalassessment.listing;

import java.util.Set;

import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NotListedReason;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Result of {@link ListingRules}: listed with one or more reasons, or not listed with one reason.
 */
@Data
@NoArgsConstructor
public class ListingDecision {

	private Set<ListingReason> reasons;

	private NotListedReason notListedReason;

	public ListingDecision(Set<ListingReason> reasons, NotListedReason notListedReason) {
		reasons = Set.copyOf(reasons);
		this.reasons = reasons;
		this.notListedReason = notListedReason;
	}

	public static ListingDecision listed(Set<ListingReason> reasons) {
		return new ListingDecision(reasons, null);
	}

	public static ListingDecision notListed(NotListedReason reason) {
		return new ListingDecision(Set.of(), reason);
	}

	public boolean listed() {
		return !reasons.isEmpty();
	}
}
