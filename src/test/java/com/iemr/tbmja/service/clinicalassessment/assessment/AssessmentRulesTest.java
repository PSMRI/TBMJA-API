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

	private static void valid(AssessmentRequest r, boolean cxr) {
		assertEquals(List.of(), AssessmentRules.validate(r, cxr, null, TODAY, TODAY.minusDays(3)));
	}

	private static void invalid(AssessmentRequest r, boolean cxr, String expected) {
		List<String> errors = AssessmentRules.validate(r, cxr, null, TODAY, TODAY.minusDays(3));
		assertTrue(errors.contains(expected), errors.toString());
	}

	@Test
	void scenario20_normalCompletes() {
		AssessmentRequest r = form(true, NORMAL, Set.of());
		valid(r, true);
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
		valid(r, true);
		assertEquals(List.of(RetestTestType.XRAY, RetestTestType.NAAT), AssessmentRules.decide(r, null).getRetests());
	}

	@Test
	void scenario25_otherInvestigationsOnly() {
		AssessmentRequest r = form(true, INCONCLUSIVE, Set.of(OTHER_INVESTIGATIONS));
		valid(r, true);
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
		valid(r, true);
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
	void pregnantOrChildCxrCannotBeMarkedAdequate() {
		AssessmentRequest adequate = new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "opacity", NOTES, NORMAL, null, null,
				null, null);
		assertEquals(List.of(AssessmentRules.PREGNANT_CXR_CANNOT_BE_ADEQUATE), AssessmentRules.validate(adequate, true,
				NoXrayRetestReason.PREGNANT, TODAY, null));
		assertEquals(List.of(AssessmentRules.CHILD_CXR_CANNOT_BE_ADEQUATE), AssessmentRules.validate(adequate, true,
				NoXrayRetestReason.CHILD, TODAY, null));
		assertEquals(List.of(), AssessmentRules.validate(adequate, true, null, TODAY, null), "anyone else: fine");
	}

	@Test
	void inadequateCxrOfPregnantOrChildCompletesWithoutRepeatXray() {
		AssessmentRequest inadequate = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, null,
				null);
		assertEquals(List.of(), AssessmentRules.validate(inadequate, true, NoXrayRetestReason.PREGNANT, TODAY, null));
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), AssessmentRules.NO_REPEAT_PREGNANT_REMARK),
				AssessmentRules.decide(inadequate, NoXrayRetestReason.PREGNANT));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Blurred film", null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_CHILD_REMARK + ". Blurred film"),
				AssessmentRules.decide(withRemark, NoXrayRetestReason.CHILD));
	}

	@Test
	void notAdequateWithoutAnXrayNeedsOnlyRemarks() {
		AssessmentRequest notAdequate = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Film not taken", null);
		assertEquals(List.of(), AssessmentRules.validate(notAdequate, false, NoXrayRetestReason.PREGNANT, TODAY, null),
				"no notes or outcome needed");
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_PREGNANT_REMARK + ". Film not taken"),
				AssessmentRules.decide(notAdequate, NoXrayRetestReason.PREGNANT));

		assertEquals(List.of(), AssessmentRules.validate(notAdequate, false, null, TODAY, null));
		assertEquals(List.of(RetestTestType.XRAY), AssessmentRules.decide(notAdequate, null).getRetests(),
				"an adult without an X-ray: the camp takes one");
	}

	@Test
	void inadequateXrayAllowsOnlyRemarks() {
		invalid(new AssessmentRequest(VISIT, TODAY, false, null, "opacity", null, NORMAL, null, null, null, null), true,
				"When the CXR quality is not adequate, only remarks can be filled.");
	}

	@Test
	void scenario28_inconclusiveWithoutAdvice() {
		invalid(form(true, INCONCLUSIVE, Set.of()), true,
				"Select at least one recommended advice for an inconclusive assessment.");
	}

	@Test
	void adviceOnlyForInconclusive() {
		invalid(form(true, NORMAL, Set.of(NAAT)), true, "Recommended advice is only for an inconclusive assessment.");
	}

	@Test
	void otherInvestigationsNeedDetails() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "x", NOTES, INCONCLUSIVE, Set.of(OTHER_INVESTIGATIONS),
				null, null, null);
		invalid(r, true, "Other investigation details are required.");
	}

	@Test
	void xrayAvailableNeedsQualityInterpretationNotesOutcome() {
		List<String> errors = AssessmentRules.validate(new AssessmentRequest(VISIT, TODAY, null, null, null, null, null, null, null,
				null, null), true, null, TODAY, null);
		assertTrue(errors.contains("Please answer whether the quality of the CXR is adequate."), errors.toString());
		assertTrue(errors.contains("Clinical interpretation of CXR is required."), errors.toString());
		assertTrue(errors.contains("Clinical assessment notes are required (at least 10 characters)."), errors.toString());
		assertTrue(errors.contains("Assessment outcome is required."), errors.toString());
	}

	@Test
	void noXrayStillNeedsOutcome_decision1a() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, null, null, null, NOTES, INCONCLUSIVE, Set.of(NAAT), null, null, null);
		valid(r, false);
		assertEquals(List.of(RetestTestType.NAAT), AssessmentRules.decide(r, null).getRetests());
		invalid(new AssessmentRequest(VISIT, TODAY, null, null, null, NOTES, null, null, null, null, null), false,
				"Assessment outcome is required.");
	}

	@Test
	void noXrayRejectsXrayAnswers() {
		invalid(new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "opacity", NOTES, NORMAL, null, null, null, null), false,
				"CXR not available: the CXR quality and interpretation cannot be filled.");
	}

	@Test
	void notesNeedTenCharacters() {
		invalid(new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "x", "too short", NORMAL, null, null, null, null), true,
				"Clinical assessment notes are required (at least 10 characters).");
	}

	@Test
	void assessmentDateRules() {
		invalid(new AssessmentRequest(VISIT, null, true, "XRAY-ORDER-1", "x", NOTES, NORMAL, null, null, null, null), true, "Assessment date is required.");
		invalid(new AssessmentRequest(VISIT, TODAY.plusDays(1), true, "XRAY-ORDER-1", "x", NOTES, NORMAL, null, null, null, null), true,
				"Assessment date cannot be after today.");
		invalid(new AssessmentRequest(VISIT, TODAY.minusDays(5), true, "XRAY-ORDER-1", "x", NOTES, NORMAL, null, null, null, null), true,
				"Assessment date cannot be before the latest screening or test date (2026-11-23).");
	}

	@Test
	void adequateCxrNeedsTheXrayOrderRead() {
		AssessmentRequest r = form(true, NORMAL, Set.of());
		r.setXrayExternalOrderID(" ");

		assertEquals(List.of(AssessmentRules.XRAY_ORDER_REQUIRED),
				AssessmentRules.validate(r, true, null, TODAY, TODAY.minusDays(3)));
	}

	@Test
	void xrayResultOfEachOutcome() {
		assertEquals("Normal", AssessmentRules.xrayResultFor(NORMAL));
		assertEquals("TB Presumptive", AssessmentRules.xrayResultFor(SUGGESTIVE_OF_TB));
		assertEquals("Abnormal but not TB Presumptive", AssessmentRules.xrayResultFor(NOT_SUGGESTIVE_OF_TB));
		assertNull(AssessmentRules.xrayResultFor(INCONCLUSIVE), "an inconclusive assessment leaves the result");
		assertNull(AssessmentRules.xrayResultFor(null));
	}
}
