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
package com.iemr.tbmja.service.clinicalassessment.assessment;

import static com.iemr.tbmja.data.enums.AssessmentAdvice.NAAT;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.OTHER_INVESTIGATIONS;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.REFER_HIGHER_CENTRE;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.REPEAT_CXR;
import static com.iemr.tbmja.data.enums.AssessmentOutcome.INCONCLUSIVE;
import static com.iemr.tbmja.data.enums.AssessmentOutcome.NORMAL;
import static com.iemr.tbmja.data.enums.AssessmentOutcome.NOT_SUGGESTIVE_OF_TB;
import static com.iemr.tbmja.data.enums.AssessmentOutcome.SUGGESTIVE_OF_TB;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

class AssessmentRulesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final String NOTES = "Persistent cough for 3 weeks";
	private static final Long VISIT = 9050471001L;

	private static AssessmentRequest form(Boolean quality, AssessmentOutcome outcome, Set<AssessmentAdvice> advice) {
		return new AssessmentRequest(VISIT, TODAY, quality, Boolean.TRUE.equals(quality) ? "XRAY-ORDER-1" : null, quality == null ? null : "Right upper zone opacity", NOTES, outcome,
				advice, advice.contains(OTHER_INVESTIGATIONS) ? "Sputum culture" : null, null, null);
	}

	@Test
	void scenario20_normalCompletes() {
		AssessmentRequest r = form(true, NORMAL, Set.of());
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null), AssessmentRules.decide(r, null));
	}

	@Test
	void scenarios21and22_notSuggestiveAndSuggestiveComplete() {
		assertEquals(CaseStatus.COMPLETED, AssessmentRules.decide(form(true, NOT_SUGGESTIVE_OF_TB, Set.of()), null).getStatus());
		assertEquals(CaseStatus.COMPLETED, AssessmentRules.decide(form(true, SUGGESTIVE_OF_TB, Set.of()), null).getStatus());
	}

	@Test
	void scenario23_inconclusiveWithNaat() {
		AssessmentDecision d = AssessmentRules.decide(form(true, INCONCLUSIVE, Set.of(NAAT)), null);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.NAAT), null), d);
	}

	@Test
	void scenario24_inconclusiveWithRepeatXrayAndNaat() {
		AssessmentRequest r = form(true, INCONCLUSIVE, Set.of(NAAT, REPEAT_CXR));
		assertEquals(List.of(RetestTestType.XRAY, RetestTestType.NAAT), AssessmentRules.decide(r, null).getRetests());
	}

	@Test
	void scenario25_otherInvestigationsOnly() {
		AssessmentRequest r = form(true, INCONCLUSIVE, Set.of(OTHER_INVESTIGATIONS));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null), AssessmentRules.decide(r, null));
	}

	@Test
	void scenario26_referralCompletesEvenWithRetestsTicked() {
		AssessmentDecision d = AssessmentRules.decide(form(true, INCONCLUSIVE, Set.of(REFER_HIGHER_CENTRE, NAAT, REPEAT_CXR)), null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null), d);
	}

	@Test
	void scenario27_inadequateXrayGoesToReReviewWithFixedRemark() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY),
				AssessmentRules.INADEQUATE_CXR_REMARK), AssessmentRules.decide(r, null));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, "Blurred film", null);
		assertEquals(AssessmentRules.INADEQUATE_CXR_REMARK + ". Blurred film",
				AssessmentRules.decide(withRemark, null).getRemarks());
	}

	@Test
	void noRepeatXrayForPregnantWomenAndChildrenAged3To13() {
		assertEquals(NoXrayRetestReason.PREGNANT, AssessmentRules.noXrayRetestReason(true, null, TODAY));
		assertEquals(NoXrayRetestReason.PREGNANT, AssessmentRules.noXrayRetestReason(true, TODAY.minusYears(13), TODAY),
				"pregnancy is named first");
		assertEquals(NoXrayRetestReason.CHILD, AssessmentRules.noXrayRetestReason(false, TODAY.minusYears(3), TODAY));
		assertEquals(NoXrayRetestReason.CHILD,
				AssessmentRules.noXrayRetestReason(false, TODAY.minusYears(14).plusDays(1), TODAY), "still 13");
		assertNull(AssessmentRules.noXrayRetestReason(false, TODAY.minusYears(14), TODAY), "14: a repeat X-ray is fine");
		assertNull(AssessmentRules.noXrayRetestReason(false, TODAY.minusYears(2), TODAY));
		assertNull(AssessmentRules.noXrayRetestReason(false, null, TODAY), "no date of birth: not a child");
	}

	@Test
	void inadequateCxrOfPregnantOrChildCompletesWithoutRepeatXray() {
		AssessmentRequest inadequate = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, null,
				null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), AssessmentRules.NO_REPEAT_PREGNANT_REMARK),
				AssessmentRules.decide(inadequate, NoXrayRetestReason.PREGNANT));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Blurred film", null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_CHILD_REMARK + ". Blurred film"),
				AssessmentRules.decide(withRemark, NoXrayRetestReason.CHILD));
	}

	@Test
	void notAdequateWithoutAnXrayDecidesByQuality() {
		AssessmentRequest notAdequate = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Film not taken", null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_PREGNANT_REMARK + ". Film not taken"),
				AssessmentRules.decide(notAdequate, NoXrayRetestReason.PREGNANT));

		assertEquals(List.of(RetestTestType.XRAY), AssessmentRules.decide(notAdequate, null).getRetests(),
				"an adult without an X-ray: the camp takes one");
	}

	@Test
	void notAdequateWinsOverTheRestOfTheForm() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, false, null, "opacity", NOTES, NORMAL,
				Set.of(NAAT), null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY),
				AssessmentRules.INADEQUATE_CXR_REMARK), AssessmentRules.decide(r, null));
	}

	@Test
	void scenario28_inconclusiveWithoutAdviceWaitsForReReview() {
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, INCONCLUSIVE, Set.of()), null));
	}

	@Test
	void adviceWithAFinalOutcomeSendsNoRetest() {
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null),
				AssessmentRules.decide(form(true, NORMAL, Set.of(NAAT, REPEAT_CXR)), null));
	}

	@Test
	void noXrayCaseIsDecidedByOutcome() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, true, null, "opacity", NOTES, INCONCLUSIVE,
				Set.of(NAAT), null, null, null);
		assertEquals(List.of(RetestTestType.NAAT), AssessmentRules.decide(r, null).getRetests());
	}

	@Test
	void savedRemarkMustFitTheColumn() {
		String room = "x".repeat(AssessmentRules.REMARKS_MAX - AssessmentRules.INADEQUATE_CXR_REMARK.length() - 2);
		assertFalse(AssessmentRules.remarksTooLong(AssessmentRules.decide(remarksWith(false, room), null)));
		assertTrue(AssessmentRules.remarksTooLong(AssessmentRules.decide(remarksWith(false, room + "x"), null)));
		assertFalse(AssessmentRules.remarksTooLong(AssessmentRules.decide(remarksWith(true, "x".repeat(200)), null)),
				"no fixed remark: the doctor's 200 characters fit");
	}

	@Test
	void childOrPregnantWomanNeverGetsTheRepeatCxrRetest() {
		AssessmentRequest repeatAndNaat = form(true, INCONCLUSIVE, Set.of(REPEAT_CXR, NAAT));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.NAAT), null),
				AssessmentRules.decide(repeatAndNaat, NoXrayRetestReason.CHILD));
		assertEquals(List.of(RetestTestType.NAAT),
				AssessmentRules.decide(repeatAndNaat, NoXrayRetestReason.PREGNANT).getRetests());
		assertEquals(List.of(RetestTestType.XRAY, RetestTestType.NAAT),
				AssessmentRules.decide(repeatAndNaat, null).getRetests(), "anyone else: both");
	}

	@Test
	void onlyRepeatCxrForChildOrPregnantWomanCompletesTheCase() {
		AssessmentRequest onlyRepeat = form(true, INCONCLUSIVE, Set.of(REPEAT_CXR));
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK),
				AssessmentRules.decide(onlyRepeat, NoXrayRetestReason.CHILD));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, true, null, "opacity", NOTES, INCONCLUSIVE,
				Set.of(REPEAT_CXR), null, "Follow up in 3 months", null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK + ". Follow up in 3 months"),
				AssessmentRules.decide(withRemark, NoXrayRetestReason.PREGNANT));
	}

	@Test
	void repeatCxrWithOtherInvestigationsForAChildWaitsForReReview() {
		AssessmentRequest r = form(true, INCONCLUSIVE, Set.of(REPEAT_CXR, OTHER_INVESTIGATIONS));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(r, NoXrayRetestReason.CHILD));
	}

	private static AssessmentRequest remarksWith(Boolean quality, String remarks) {
		return new AssessmentRequest(VISIT, TODAY, quality, null, null, null, null, null, null, remarks, null);
	}
}
