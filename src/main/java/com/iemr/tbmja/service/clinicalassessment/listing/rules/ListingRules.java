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
package com.iemr.tbmja.service.clinicalassessment.listing.rules;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_MAX_AGE;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_MIN_AGE;

import java.time.LocalDate;
import java.time.Period;
import java.util.EnumSet;
import java.util.Set;

import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.NotListedReason;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.dto.clinicalassessment.listing.Evidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingDecision;

/**
 * Decides whether a beneficiary goes on the Clinical Specialist's list. No database
 * access: the listing job builds the {@link Evidence} and stores the result.
 *
 * <ul>
 * <li>NAAT positive: never listed (confirmed TB).</li>
 * <li>No camp: never listed (no doctor to send it to).</li>
 * <li>A: X-ray ABNORMAL and NAAT NEGATIVE or NOT_DONE.</li>
 * <li>B: X-ray NOT_DONE, symptomatic or a risk factor, and NAAT NEGATIVE or NOT_DONE.</li>
 * <li>C: aged 3 to 14 in full years on {@code today}, whatever the tests.</li>
 * <li>D: a government-machine test is waiting for its result and has documents, whatever the other tests.</li>
 * <li>Otherwise not listed: RESULT_PENDING if an X-ray or NAAT result is awaited, else NOT_ELIGIBLE.</li>
 * </ul>
 */
public final class ListingRules {

	private ListingRules() {
	}

	public static ListingDecision decide(Evidence evidence, LocalDate today) {
		if (evidence.getNaat() == NaatState.POSITIVE) {
			return ListingDecision.notListed(NotListedReason.NAAT_POSITIVE);
		}
		if (evidence.getVanID() == null) {
			return ListingDecision.notListed(NotListedReason.NO_CAMP);
		}

		boolean naatNegativeOrNotDone = evidence.getNaat() == NaatState.NEGATIVE
				|| evidence.getNaat() == NaatState.NOT_DONE;
		Set<ListingReason> reasons = EnumSet.noneOf(ListingReason.class);
		if (evidence.getXray() == XrayState.ABNORMAL && naatNegativeOrNotDone) {
			reasons.add(ListingReason.ABNORMAL_CXR);
		}
		if (evidence.getXray() == XrayState.NOT_DONE && (evidence.isSymptomatic() || evidence.isRiskFactor())
				&& naatNegativeOrNotDone) {
			reasons.add(ListingReason.NO_CXR_HIGH_RISK);
		}
		if (isChild(evidence.getDateOfBirth(), today)) {
			reasons.add(ListingReason.CHILD);
		}
		if (evidence.isGovtTestAwaitingResult()) {
			reasons.add(ListingReason.GOVT_TEST_AWAITING_RESULT);
		}

		if (!reasons.isEmpty()) {
			return ListingDecision.listed(reasons);
		}
		boolean pending = evidence.getXray() == XrayState.PENDING || evidence.getNaat() == NaatState.PENDING;
		return ListingDecision.notListed(pending ? NotListedReason.RESULT_PENDING : NotListedReason.NOT_ELIGIBLE);
	}

	/** Aged 3 to 14 in full years on {@code today}. */
	static boolean isChild(LocalDate dateOfBirth, LocalDate today) {
		if (dateOfBirth == null || dateOfBirth.isAfter(today)) {
			return false;
		}
		int age = Period.between(dateOfBirth, today).getYears();
		return age >= CHILD_MIN_AGE && age <= CHILD_MAX_AGE;
	}
}
