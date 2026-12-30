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
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

class AssessmentRulesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final String NOTES = "Persistent cough for 3 weeks";
	private static final Long VISIT = 9050471001L;

	private static AssessmentRequest form(Boolean quality, AssessmentOutcome outcome, Set<AssessmentAdvice> advice) {
		return new AssessmentRequest(VISIT, TODAY, quality, Boolean.TRUE.equals(quality) ? "XRAY-ORDER-1" : null, quality == null ? null : "Right upper zone opacity", NOTES, outcome,
				advice, advice.contains(OTHER_INVESTIGATIONS) ? "Sputum culture" : null, null, null, null, null, null, null, null, null, null);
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
	void scenario26_referralGivesReferHcEvenWithRetestsTicked() {
		AssessmentDecision d = AssessmentRules.decide(form(true, INCONCLUSIVE, Set.of(REFER_HIGHER_CENTRE, NAAT, REPEAT_CXR)), null);
		assertEquals(new AssessmentDecision(CaseStatus.REFER_HC, List.of(), null), d);
	}

	@Test
	void referralGivesReferHcWhateverElseIsOnTheForm() {
		Set<AssessmentAdvice> refer = Set.of(REFER_HIGHER_CENTRE);
		assertEquals(CaseStatus.REFER_HC, AssessmentRules.decide(form(true, SUGGESTIVE_OF_TB, refer), null).getStatus());
		assertEquals(CaseStatus.REFER_HC, AssessmentRules.decide(form(true, NORMAL, refer), null).getStatus());
		assertEquals(new AssessmentDecision(CaseStatus.REFER_HC, List.of(), null),
				AssessmentRules.decide(form(false, null, refer), null), "CXR not adequate: no repeat X-ray either");
		assertEquals(CaseStatus.REFER_HC,
				AssessmentRules.decide(form(true, INCONCLUSIVE, refer), NoXrayRetestReason.CHILD).getStatus());
	}

	@Test
	void scenario27_inadequateXrayGoesToReReviewWithFixedRemark() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY),
				AssessmentRules.INADEQUATE_CXR_REMARK), AssessmentRules.decide(r, null));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, "Blurred film", null, null, null, null, null, null, null, null);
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
				null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), AssessmentRules.NO_REPEAT_PREGNANT_REMARK),
				AssessmentRules.decide(inadequate, NoXrayRetestReason.PREGNANT));

		AssessmentRequest withRemark = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Blurred film", null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_CHILD_REMARK + ". Blurred film"),
				AssessmentRules.decide(withRemark, NoXrayRetestReason.CHILD));
	}

	@Test
	void notAdequateWithoutAnXrayDecidesByQuality() {
		AssessmentRequest notAdequate = new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				"Film not taken", null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.NO_REPEAT_PREGNANT_REMARK + ". Film not taken"),
				AssessmentRules.decide(notAdequate, NoXrayRetestReason.PREGNANT));

		assertEquals(List.of(RetestTestType.XRAY), AssessmentRules.decide(notAdequate, null).getRetests(),
				"an adult without an X-ray: the camp takes one");
	}

	@Test
	void notAdequateWinsOverTheRestOfTheForm() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, false, null, "opacity", NOTES, NORMAL,
				Set.of(NAAT), null, null, null, null, null, null, null, null, null, null);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY),
				AssessmentRules.INADEQUATE_CXR_REMARK), AssessmentRules.decide(r, null));
	}

	@Test
	void scenario28_inconclusiveWithoutAdviceWaitsForReReview() {
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, INCONCLUSIVE, Set.of()), null));
	}

	@Test
	void adviceWithAFinalOutcomeStillSendsTheCaseToReReview() {
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY, RetestTestType.NAAT), null),
				AssessmentRules.decide(form(true, NORMAL, Set.of(NAAT, REPEAT_CXR)), null));
	}

	@Test
	void noXrayCaseIsDecidedByOutcome() {
		AssessmentRequest r = new AssessmentRequest(VISIT, TODAY, true, null, "opacity", NOTES, INCONCLUSIVE,
				Set.of(NAAT), null, null, null, null, null, null, null, null, null, null);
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
	void furtherEvaluationAlwaysGoesToReReviewWithTheAdvisedRetests() {
		AssessmentOutcome further = AssessmentOutcome.FURTHER_EVALUATION_REQUIRED;
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, further, Set.of()), null), "no advice: Re-review, no retests");
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY, RetestTestType.NAAT), null),
				AssessmentRules.decide(form(true, further, Set.of(REPEAT_CXR, NAAT)), null));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, further, Set.of(REPEAT_CXR)), NoXrayRetestReason.CHILD),
				"a child gets no X-ray retest but stays in Re-review");
		assertEquals(CaseStatus.REFER_HC,
				AssessmentRules.decide(form(true, further, Set.of(REFER_HIGHER_CENTRE, NAAT)), null).getStatus());
	}

	@Test
	void everyOtherNewOutcomeCompletesTheCaseWithoutAdvice() {
		for (AssessmentOutcome outcome : COMPLETING_OUTCOMES) {
			assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null),
					AssessmentRules.decide(form(true, outcome, Set.of()), null), outcome.name());
			assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null),
					AssessmentRules.decide(form(true, outcome, Set.of(AssessmentAdvice.NONE)), null), outcome.name());
		}
	}

	@Test
	void adviceDecidesTheCaseWhateverTheOutcome() {
		for (AssessmentOutcome outcome : COMPLETING_OUTCOMES) {
			assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.NAAT), null),
					AssessmentRules.decide(form(true, outcome, Set.of(NAAT)), null), outcome.name());
			assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY), null),
					AssessmentRules.decide(form(true, outcome, Set.of(REPEAT_CXR)), null), outcome.name());
			assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
					AssessmentRules.decide(form(true, outcome, Set.of(OTHER_INVESTIGATIONS)), null),
					outcome.name() + ": Other investigations waits for re-review without a retest");
		}
	}

	@Test
	void childOrPregnantWomanWithOnlyRepeatCxrIsCompletedWhateverTheOutcomeButFurtherEvaluation() {
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK),
				AssessmentRules.decide(form(true, AssessmentOutcome.PULMONARY_TB, Set.of(REPEAT_CXR)), NoXrayRetestReason.CHILD));
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(),
				AssessmentRules.REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK),
				AssessmentRules.decide(form(true, NORMAL, Set.of(REPEAT_CXR)), NoXrayRetestReason.PREGNANT));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, AssessmentOutcome.FURTHER_EVALUATION_REQUIRED, Set.of(REPEAT_CXR)),
						NoXrayRetestReason.CHILD), "Further evaluation always stays in Re-review");
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, NORMAL, Set.of(REPEAT_CXR, OTHER_INVESTIGATIONS)), NoXrayRetestReason.CHILD),
				"Other investigations is still waited for");
	}

	@Test
	void otherInvestigationsNeedsItsDetails() {
		AssessmentRequest withDetails = form(true, NORMAL, Set.of(OTHER_INVESTIGATIONS));
		assertFalse(AssessmentRules.otherInvestigationDetailsMissing(withDetails));
		withDetails.setOtherInvestigationDetails("  ");
		assertTrue(AssessmentRules.otherInvestigationDetailsMissing(withDetails));
		assertFalse(AssessmentRules.otherInvestigationDetailsMissing(form(true, NORMAL, Set.of(NAAT))));
	}

	private static final List<AssessmentOutcome> COMPLETING_OUTCOMES = List.of(
			AssessmentOutcome.NO_SIGNIFICANT_ABNORMALITY, AssessmentOutcome.PULMONARY_TB, AssessmentOutcome.EPTB,
			AssessmentOutcome.PULMONARY_AND_EPTB, AssessmentOutcome.OTHER_RESPIRATORY,
			AssessmentOutcome.OTHER_NON_RESPIRATORY, NORMAL, SUGGESTIVE_OF_TB, NOT_SUGGESTIVE_OF_TB);

	@Test
	void eptbAndOtherRespiratoryNeedTheirOwnSubConditions() {
		assertEquals(AssessmentRules.SUB_CONDITION_REQUIRED,
				AssessmentRules.outcomeDetailsProblem(outcomeDetails(AssessmentOutcome.EPTB, null, null)));
		assertEquals(AssessmentRules.SUB_CONDITION_REQUIRED,
				AssessmentRules.outcomeDetailsProblem(outcomeDetails(AssessmentOutcome.OTHER_RESPIRATORY, Set.of(), null)));
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(AssessmentOutcome.EPTB,
				Set.of(OutcomeSubCondition.EPTB_PLEURAL, OutcomeSubCondition.EPTB_OTHER), null)));
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(AssessmentOutcome.OTHER_RESPIRATORY,
				Set.of(OutcomeSubCondition.RESP_ASTHMA), null)));
		assertEquals(AssessmentRules.SUB_CONDITION_NOT_OF_OUTCOME, AssessmentRules.outcomeDetailsProblem(
				outcomeDetails(AssessmentOutcome.EPTB, Set.of(OutcomeSubCondition.RESP_ASTHMA), null)));
		assertEquals(AssessmentRules.SUB_CONDITION_NOT_OF_OUTCOME, AssessmentRules.outcomeDetailsProblem(
				outcomeDetails(AssessmentOutcome.PULMONARY_AND_EPTB, Set.of(OutcomeSubCondition.EPTB_CNS), null)),
				"only EPTB has EPTB sub-conditions");
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(NORMAL, null, null)));
	}

	@Test
	void otherNonRespiratoryNeedsTenToThousandCharacters() {
		AssessmentOutcome other = AssessmentOutcome.OTHER_NON_RESPIRATORY;
		assertEquals(AssessmentRules.OTHER_NON_RESPIRATORY_REQUIRED,
				AssessmentRules.outcomeDetailsProblem(outcomeDetails(other, null, null)));
		assertEquals(AssessmentRules.OTHER_NON_RESPIRATORY_REQUIRED,
				AssessmentRules.outcomeDetailsProblem(outcomeDetails(other, null, "  too short  ")), "9 after trim");
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(other, null, "Thyroid nodule")));
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(other, null, "x".repeat(1000))));
		assertEquals(AssessmentRules.OTHER_NON_RESPIRATORY_REQUIRED,
				AssessmentRules.outcomeDetailsProblem(outcomeDetails(other, null, "x".repeat(1001))));
		assertNull(AssessmentRules.outcomeDetailsProblem(outcomeDetails(NORMAL, null, "x")),
				"the text is only checked with its outcome");
	}

	private static AssessmentRequest outcomeDetails(AssessmentOutcome outcome, Set<OutcomeSubCondition> subConditions,
			String otherNonRespiratory) {
		return new AssessmentRequest(VISIT, TODAY, true, null, null, null, outcome, null, null, null, null, null, null,
				null, null, subConditions, otherNonRespiratory, null);
	}

	@Test
	void adviceNoneCannotBeCombinedWithOtherAdvice() {
		assertFalse(AssessmentRules.adviceNoneWithOtherAdvice(form(true, INCONCLUSIVE, Set.of(AssessmentAdvice.NONE))));
		assertTrue(AssessmentRules.adviceNoneWithOtherAdvice(form(true, INCONCLUSIVE, Set.of(AssessmentAdvice.NONE, NAAT))));
		assertFalse(AssessmentRules.adviceNoneWithOtherAdvice(form(true, INCONCLUSIVE, Set.of(NAAT, REPEAT_CXR))));
		assertFalse(AssessmentRules.adviceNoneWithOtherAdvice(form(true, INCONCLUSIVE, Set.of())));
	}

	@Test
	void adviceNoneMovesTheCaseByItsOutcome() {
		Set<AssessmentAdvice> none = Set.of(AssessmentAdvice.NONE);
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, INCONCLUSIVE, none), null), "Inconclusive: Re-review, no retests");
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, AssessmentOutcome.FURTHER_EVALUATION_REQUIRED, none), null));
		assertEquals(new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), null),
				AssessmentRules.decide(form(true, INCONCLUSIVE, none), NoXrayRetestReason.CHILD),
				"a child is not completed: None is not Repeat CXR");
		assertEquals(new AssessmentDecision(CaseStatus.COMPLETED, List.of(), null),
				AssessmentRules.decide(form(true, AssessmentOutcome.PULMONARY_TB, none), null));
	}

	@Test
	void cxrSubOptionsAreOptionalButNeedTheirCategory() {
		String lungs = "[\"LUNG_OPACITIES\"]";
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr(lungs, null)), "sub-options are optional");
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr(null, null)));
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(
				cxr(lungs, "{\"LUNG_OPACITIES\":[\"CONSOLIDATION\",\"NODULAR_OPACITY\"]}")));
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr(lungs, "{\"LUCENCY\":[]}")),
				"a category with no sub-options listed is fine");
		assertTrue(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr(lungs,
				"{\"LUNG_OPACITIES\":[\"NODULAR_OPACITY\"],\"LUCENCY\":[\"PNEUMOTHORAX\"]}")));
		assertTrue(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr(null, "{\"LUNG_VOLUME_CHANGES\":[\"COLLAPSE\"]}")));
	}

	private static AssessmentRequest cxr(String categories, String subOptions) {
		return new AssessmentRequest(VISIT, TODAY, true, null, null, null, NORMAL, null, null, null, null, categories,
				subOptions, null, null, null, null, null);
	}

	private static final String OPACITIES_OTHER_SITES = "{\"abnormalityLocation\":{"
			+ "\"LUNG_OPACITIES\":[\"RIGHT_UPPER_ZONE\",\"OTHER_SITES\"],\"CAVITARY_LESIONS\":[\"HEART\"]}}";

	@Test
	void eachCategoryWithOtherSitesNeedsItsOwnText() {
		assertEquals(CxrInterpretationCategory.LUNG_OPACITIES,
				AssessmentRules.categoryMissingOtherSites(locations(OPACITIES_OTHER_SITES, null)));
		assertEquals(CxrInterpretationCategory.LUNG_OPACITIES, AssessmentRules.categoryMissingOtherSites(
				locations(OPACITIES_OTHER_SITES, "{\"LUNG_OPACITIES\":\"  \"}")), "blank text");
		assertEquals(CxrInterpretationCategory.LUNG_OPACITIES, AssessmentRules.categoryMissingOtherSites(
				locations(OPACITIES_OTHER_SITES, "{\"CAVITARY_LESIONS\":\"Spine\"}")), "another category's text");
		assertNull(AssessmentRules.categoryMissingOtherSites(
				locations(OPACITIES_OTHER_SITES, "{\"LUNG_OPACITIES\":\"Right apex\"}")));
		assertNull(AssessmentRules.categoryMissingOtherSites(locations("{\"LUNG_OPACITIES\":[\"CONSOLIDATION\"]}", null)),
				"locations are optional");
		assertNull(AssessmentRules.categoryMissingOtherSites(locations(null, null)));
	}

	@Test
	void locationsNeedTheirCategoryChosenToo() {
		String locations = "{\"abnormalityLocation\":{\"CAVITARY_LESIONS\":[\"LEFT_UPPER_ZONE\"]}}";
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr("[\"CAVITARY_LESIONS\"]", locations)));
		assertTrue(AssessmentRules.cxrSubOptionWithoutItsCategory(cxr("[\"LUNG_OPACITIES\"]", locations)));
		assertFalse(AssessmentRules.cxrSubOptionWithoutItsCategory(
				cxr("[\"LUNG_OPACITIES\"]", "{\"abnormalityLocation\":{\"CAVITARY_LESIONS\":[]}}")),
				"no locations ticked");
	}

	private static AssessmentRequest locations(String subOptions, String otherSites) {
		return new AssessmentRequest(VISIT, TODAY, true, null, null, null, NORMAL, null, null, null, null, null,
				subOptions, null, otherSites, null, null, null);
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
				Set.of(REPEAT_CXR), null, "Follow up in 3 months", null, null, null, null, null, null, null, null);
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
		return new AssessmentRequest(VISIT, TODAY, quality, null, null, null, null, null, null, remarks, null, null, null, null, null, null, null, null);
	}
}
