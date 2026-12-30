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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.NotListedReason;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.dto.clinicalassessment.listing.Evidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingDecision;

/** Listing scenarios of the listing rules (the listing job's own scenarios are tested in the job's tests). */
class ListingRulesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final LocalDate ADULT = LocalDate.of(1980, 5, 1);
	private static final Integer CAMP = 409;

	private static XrayState xray(String text) {
		return ResultValues.xray(text).orElseThrow();
	}

	private static NaatState naat(String text) {
		return ResultValues.naat(text).orElseThrow();
	}

	private static ListingDecision decide(XrayState xray, NaatState naat, boolean symptomatic, boolean risk,
			LocalDate dob, Integer vanID) {
		return ListingRules.decide(new Evidence(xray, naat, symptomatic, risk, dob, vanID), TODAY);
	}

	private static void assertListed(ListingDecision decision, ListingReason... reasons) {
		assertTrue(decision.listed());
		assertEquals(Set.of(reasons), decision.getReasons());
		assertNull(decision.getNotListedReason());
	}

	private static void assertNotListed(ListingDecision decision, NotListedReason reason) {
		assertFalse(decision.listed());
		assertEquals(reason, decision.getNotListedReason());
	}

	@Test
	void s01_tbPresumptiveXrayAndNaatNotDetected() {
		assertListed(decide(xray("TB Presumptive"), naat("MTB not detected"), false, false, ADULT, CAMP),
				ListingReason.ABNORMAL_CXR);
	}

	@Test
	void appAbnormalXrayAndTrueNatNotDetectedIsListed() {
		assertListed(decide(xray("Abnormal"), naat("Not Detected"), false, false, ADULT, CAMP),
				ListingReason.ABNORMAL_CXR);
	}

	@Test
	void appTrueNatDetectedIsNotListed() {
		assertNotListed(decide(xray("Abnormal"), naat("Detected"), true, true, ADULT, CAMP),
				NotListedReason.NAAT_POSITIVE);
	}

	@Test
	void s02_positiveXrayAndNaatNotConducted() {
		assertListed(decide(xray("Positive"), NaatState.NOT_DONE, false, false, ADULT, CAMP),
				ListingReason.ABNORMAL_CXR);
	}

	@Test
	void s03_deviceAbnormalButNotTbPresumptiveNoNaat() {
		assertListed(decide(xray("Abnormal but not TB Presumptive"), null, false, false, ADULT, CAMP),
				ListingReason.ABNORMAL_CXR);
	}

	@Test
	void s04_abnormalXrayWithNaatPendingWaitsThenListed() {
		assertNotListed(decide(XrayState.ABNORMAL, NaatState.PENDING, true, false, ADULT, CAMP),
				NotListedReason.RESULT_PENDING);
		assertListed(decide(XrayState.ABNORMAL, NaatState.NEGATIVE, true, false, ADULT, CAMP),
				ListingReason.ABNORMAL_CXR);
	}

	@Test
	void s05_abnormalXrayButNaatDetected() {
		assertNotListed(decide(xray("TB Presumptive"), naat("MTB detected"), true, true, ADULT, CAMP),
				NotListedReason.NAAT_POSITIVE);
	}

	@Test
	void s06_normalXraySymptomaticAdultNaatNegative() {
		assertNotListed(decide(xray("Normal"), naat("MTB not detected"), true, true, ADULT, CAMP),
				NotListedReason.NOT_ELIGIBLE);
	}

	@Test
	void s07_pregnantNoXraySymptomaticNaatNegative() {
		assertListed(decide(XrayState.NOT_DONE, NaatState.NEGATIVE, true, false, ADULT, CAMP),
				ListingReason.NO_CXR_HIGH_RISK);
	}

	@Test
	void s08_xrayRefusedSmokerNoSymptomsNaatNotDone() {
		assertListed(decide(XrayState.NOT_DONE, NaatState.NOT_DONE, false, true, ADULT, CAMP),
				ListingReason.NO_CXR_HIGH_RISK);
	}

	@Test
	void s09_xrayRefusedNoSymptomsNoRiskAdult() {
		assertNotListed(decide(XrayState.NOT_DONE, NaatState.NOT_DONE, false, false, ADULT, CAMP),
				NotListedReason.NOT_ELIGIBLE);
	}

	@Test
	void s10_xrayConductedResultNotEntered() {
		assertNotListed(decide(XrayState.PENDING, NaatState.NOT_DONE, true, true, ADULT, CAMP),
				NotListedReason.RESULT_PENDING);
	}

	@Test
	void s11_child9WithNormalXray() {
		assertListed(decide(XrayState.NORMAL, NaatState.NOT_DONE, false, false, LocalDate.of(2017, 3, 10), CAMP),
				ListingReason.CHILD);
	}

	@Test
	void s12_child9WithAbnormalXrayAndNaatNegativeIsOneCaseWithTwoReasons() {
		assertListed(decide(XrayState.ABNORMAL, NaatState.NEGATIVE, false, false, LocalDate.of(2017, 3, 10), CAMP),
				ListingReason.ABNORMAL_CXR, ListingReason.CHILD);
	}

	@Test
	void s13_childListedFromThirdBirthdayUntilFifteenth() {
		assertFalse(ListingRules.isChild(LocalDate.of(2023, 11, 27), TODAY), "one day before 3rd birthday");
		assertTrue(ListingRules.isChild(LocalDate.of(2023, 11, 26), TODAY), "3rd birthday");
		assertTrue(ListingRules.isChild(LocalDate.of(2011, 11, 27), TODAY), "last day aged 14");
		assertFalse(ListingRules.isChild(LocalDate.of(2011, 11, 26), TODAY), "15th birthday");
		assertFalse(ListingRules.isChild(null, TODAY), "unknown DOB");
		assertFalse(ListingRules.isChild(LocalDate.of(2027, 1, 1), TODAY), "DOB in the future");
	}

	@Test
	void s14_naatIndeterminateIsNoResultYet() {
		assertTrue(ResultValues.naat("Indeterminate").isEmpty());
		assertNotListed(decide(XrayState.ABNORMAL, NaatState.PENDING, false, false, ADULT, CAMP),
				NotListedReason.RESULT_PENDING);
	}

	@Test
	void s15_unknownResultTextIsNoResult() {
		assertTrue(ResultValues.xray("Grade 3 shadow").isEmpty());
		assertTrue(ResultValues.naat("Rif resistance unknown").isEmpty());
	}

	@Test
	void s18_noCampOnTheRecords() {
		assertNotListed(decide(XrayState.ABNORMAL, NaatState.NEGATIVE, true, true, ADULT, null),
				NotListedReason.NO_CAMP);
	}

	@Test
	void childWithPendingTestsIsStillListed() {
		assertListed(decide(XrayState.PENDING, NaatState.PENDING, false, false, LocalDate.of(2018, 1, 1), CAMP),
				ListingReason.CHILD);
	}

	@Test
	void childWithNaatPositiveIsNotListed() {
		assertNotListed(decide(XrayState.NORMAL, NaatState.POSITIVE, false, false, LocalDate.of(2018, 1, 1), CAMP),
				NotListedReason.NAAT_POSITIVE);
	}

	@Test
	void ruleD_govtTestAwaitingResultIsListedWhateverTheOtherTests() {
		assertListed(govtTestAwaitingResult(XrayState.PENDING, NaatState.NOT_DONE, ADULT, CAMP),
				ListingReason.GOVT_TEST_AWAITING_RESULT);
		assertListed(govtTestAwaitingResult(XrayState.PENDING, NaatState.PENDING, ADULT, CAMP),
				ListingReason.GOVT_TEST_AWAITING_RESULT);
		assertListed(govtTestAwaitingResult(XrayState.NORMAL, NaatState.NEGATIVE, ADULT, CAMP),
				ListingReason.GOVT_TEST_AWAITING_RESULT);
	}

	@Test
	void ruleD_isStillNeverListedWithNaatPositiveOrWithoutACamp() {
		assertNotListed(govtTestAwaitingResult(XrayState.PENDING, NaatState.POSITIVE, ADULT, CAMP),
				NotListedReason.NAAT_POSITIVE);
		assertNotListed(govtTestAwaitingResult(XrayState.PENDING, NaatState.NOT_DONE, ADULT, null),
				NotListedReason.NO_CAMP);
	}

	@Test
	void childWithAGovtTestAwaitingResultHasBothReasons() {
		assertListed(govtTestAwaitingResult(XrayState.PENDING, NaatState.NOT_DONE, LocalDate.of(2018, 1, 1), CAMP),
				ListingReason.CHILD, ListingReason.GOVT_TEST_AWAITING_RESULT);
	}

	@Test
	void aiInvalidXrayIsNoLongerAReasonToList() {
		assertNotListed(decide(xray("AI Invalid Result"), NaatState.NOT_DONE, false, false, ADULT, CAMP),
				NotListedReason.NOT_ELIGIBLE);
		assertNotListed(decide(XrayState.INVALID, NaatState.NEGATIVE, true, true, ADULT, CAMP),
				NotListedReason.NOT_ELIGIBLE);
	}

	private static ListingDecision govtTestAwaitingResult(XrayState xray, NaatState naat, LocalDate dob,
			Integer vanID) {
		Evidence evidence = new Evidence(xray, naat, false, false, dob, vanID);
		evidence.setGovtTestAwaitingResult(true);
		return ListingRules.decide(evidence, TODAY);
	}

	@Test
	void missingStatesCountAsNotDone() {
		Evidence evidence = new Evidence(null, null, true, false, ADULT, CAMP);
		assertEquals(XrayState.NOT_DONE, evidence.getXray());
		assertEquals(NaatState.NOT_DONE, evidence.getNaat());
		assertListed(ListingRules.decide(evidence, TODAY), ListingReason.NO_CXR_HIGH_RISK);
	}
}
