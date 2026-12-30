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

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.NO_XRAY_RETEST_CHILD_MAX_AGE;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.NO_XRAY_RETEST_CHILD_MIN_AGE;

import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.iemr.tbmja.data.enums.AbnormalityLocation;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.CxrInterpretationSubOption;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

/**
 * What a submitted assessment does to its case (PRD 1, "C. Clinical Assessment Form"). No database access. The form
 * itself is mostly not checked here: the UI makes the fields required, and the backend saves what it sends.
 * <ul>
 * <li>{@link #decide}: the new status, the retests for the camp and the remarks.</li>
 * <li>{@link #noXrayRetestReason}: a pregnant woman or a child aged 3 to 13 gets no repeat X-ray (not for an
 * inadequate CXR, not for Repeat CXR advice).</li>
 * <li>{@link #remarksTooLong}: so the saved remark fits in its column.</li>
 * <li>{@link #categoryMissingOtherSites}: "Other sites" chosen as a location of abnormality of a CXR category needs
 * that category's text.</li>
 * <li>{@link #cxrSubOptionWithoutItsCategory}: a CXR sub-option or location of abnormality needs its category
 * chosen.</li>
 * <li>{@link #adviceNoneWithOtherAdvice}: advice "None" cannot be combined with other advice.</li>
 * <li>{@link #otherInvestigationDetailsMissing}: "Other investigations" needs its details.</li>
 * <li>{@link #outcomeDetailsProblem}: the outcome's sub-conditions and "Other non-respiratory condition" text.</li>
 * </ul>
 * "Refer to higher centre" advice always gives the case the status REFER_HC, whatever else is on the form (other
 * advice is recorded, no retest is sent).
 */
public final class AssessmentRules {

	/** Remark the PRD sets when the X-ray quality is not adequate. */
	public static final String INADEQUATE_CXR_REMARK = "Quality of CXR is inadequate and needs to get CXR done again";
	/** Remark of an inadequate CXR that completes the case without a repeat X-ray (pregnant woman / child). */
	public static final String NO_REPEAT_PREGNANT_REMARK = "CXR inadequate, no repeat (pregnancy)";
	public static final String NO_REPEAT_CHILD_REMARK = "CXR inadequate, no repeat (child aged 3 to 13)";
	/**
	 * Remark when Repeat CXR is the only advice for a pregnant woman or a child (outcome other than Further evaluation
	 * required): no repeat X-ray may be asked, so the case is completed.
	 */
	public static final String REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK = "Repeat CXR not advised (pregnancy)";
	public static final String REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK = "Repeat CXR not advised (child aged 3 to 13)";
	/** Size of t_clinical_assessment.Remarks. */
	static final int REMARKS_MAX = 200;
	public static final String REMARKS_TOO_LONG = "Remarks are too long: together with the remark the system adds, "
			+ "they must fit in " + REMARKS_MAX + " characters.";
	public static final String OTHER_SITES_REQUIRED = "Other sites is required for category %s when Other sites is "
			+ "selected.";
	public static final String CXR_SUB_OPTION_NOT_OF_CATEGORY = "CXR sub-options and abnormality locations must belong "
			+ "to a chosen category.";
	public static final String ADVICE_NONE_WITH_OTHER_ADVICE = "Advice None cannot be combined with other advice.";
	public static final String OTHER_INVESTIGATION_DETAILS_REQUIRED = "Other investigation details are required when "
			+ "Other investigations is selected.";
	public static final String SUB_CONDITION_REQUIRED = "Choose at least one sub-condition for the chosen outcome.";
	public static final String SUB_CONDITION_NOT_OF_OUTCOME = "Sub-conditions must belong to the chosen outcome.";
	/** Length of the "Other non-respiratory condition" text on submit. */
	static final int OTHER_NON_RESPIRATORY_MIN = 10;
	static final int OTHER_NON_RESPIRATORY_MAX = 1000;
	public static final String OTHER_NON_RESPIRATORY_REQUIRED = "Other non-respiratory condition must be "
			+ OTHER_NON_RESPIRATORY_MIN + " to " + OTHER_NON_RESPIRATORY_MAX + " characters.";

	private AssessmentRules() {
	}

	/**
	 * Why no repeat chest X-ray may be asked for this person on {@code on}: PREGNANT (checked first), CHILD when aged
	 * 3 to 13 in full years, or null when a repeat X-ray is fine. No date of birth: not a child.
	 */
	public static NoXrayRetestReason noXrayRetestReason(boolean pregnant, LocalDate dateOfBirth, LocalDate on) {
		if (pregnant) {
			return NoXrayRetestReason.PREGNANT;
		}
		if (dateOfBirth == null || on == null || dateOfBirth.isAfter(on)) {
			return null;
		}
		int age = Period.between(dateOfBirth, on).getYears();
		if (age >= NO_XRAY_RETEST_CHILD_MIN_AGE && age <= NO_XRAY_RETEST_CHILD_MAX_AGE) {
			return NoXrayRetestReason.CHILD;
		}
		return null;
	}


	/**
	 * True when the remark to be saved does not fit in its column ({@value #REMARKS_MAX}). It can only happen when
	 * the decision puts a fixed remark in front of the doctor's; the UI cannot know about that.
	 */
	public static boolean remarksTooLong(AssessmentDecision decision) {
		return decision.getRemarks() != null && decision.getRemarks().length() > REMARKS_MAX;
	}

	/**
	 * The first CXR category with OTHER_SITES among its locations of abnormality but no "Other sites" text of its
	 * own; null when every such category has its text. The JSON text must already be checked
	 * ({@link CxrInterpretationJson}).
	 */
	public static CxrInterpretationCategory categoryMissingOtherSites(AssessmentRequest r) {
		Map<CxrInterpretationCategory, Set<AbnormalityLocation>> locations = CxrInterpretationJson
				.locations(r.getCxrInterpretationSubOptions());
		Map<CxrInterpretationCategory, String> otherSites = CxrInterpretationJson
				.otherSites(r.getAbnormalityLocationOtherSites());
		for (Map.Entry<CxrInterpretationCategory, Set<AbnormalityLocation>> entry : locations.entrySet()) {
			boolean otherSitesChosen = entry.getValue().contains(AbnormalityLocation.OTHER_SITES);
			if (otherSitesChosen && blank(otherSites.get(entry.getKey()))) {
				return entry.getKey();
			}
		}
		return null;
	}

	/** True when advice NONE is ticked together with any other advice. */
	public static boolean adviceNoneWithOtherAdvice(AssessmentRequest r) {
		Set<AssessmentAdvice> advice = r.getAdvice();
		return advice != null && advice.contains(AssessmentAdvice.NONE) && advice.size() > 1;
	}

	/** True when "Other investigations" is advised but its details are empty. */
	public static boolean otherInvestigationDetailsMissing(AssessmentRequest r) {
		Set<AssessmentAdvice> advice = r.getAdvice();
		boolean otherInvestigations = advice != null && advice.contains(AssessmentAdvice.OTHER_INVESTIGATIONS);
		return otherInvestigations && blank(r.getOtherInvestigationDetails());
	}

	/**
	 * True when sub-options or locations of abnormality are given for a CXR interpretation category that is not
	 * chosen. Both are optional. The JSON text must already be checked ({@link CxrInterpretationJson}).
	 */
	public static boolean cxrSubOptionWithoutItsCategory(AssessmentRequest r) {
		Set<CxrInterpretationCategory> categories = CxrInterpretationJson.categories(r.getCxrInterpretationCategories());
		Map<CxrInterpretationCategory, Set<CxrInterpretationSubOption>> subOptions = CxrInterpretationJson
				.subOptions(r.getCxrInterpretationSubOptions());
		for (Map.Entry<CxrInterpretationCategory, Set<CxrInterpretationSubOption>> entry : subOptions.entrySet()) {
			boolean hasSubOptions = !entry.getValue().isEmpty();
			if (hasSubOptions && !categories.contains(entry.getKey())) {
				return true;
			}
		}
		Map<CxrInterpretationCategory, Set<AbnormalityLocation>> locations = CxrInterpretationJson
				.locations(r.getCxrInterpretationSubOptions());
		for (Map.Entry<CxrInterpretationCategory, Set<AbnormalityLocation>> entry : locations.entrySet()) {
			boolean hasLocations = !entry.getValue().isEmpty();
			if (hasLocations && !categories.contains(entry.getKey())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * What is wrong with the outcome's details on submit, or null when nothing is:
	 * <ul>
	 * <li>EPTB and OTHER_RESPIRATORY need at least one sub-condition.</li>
	 * <li>Every sub-condition must belong to the chosen outcome (so no other outcome may have any).</li>
	 * <li>OTHER_NON_RESPIRATORY needs its text, {@value #OTHER_NON_RESPIRATORY_MIN} to
	 * {@value #OTHER_NON_RESPIRATORY_MAX} characters.</li>
	 * </ul>
	 */
	public static String outcomeDetailsProblem(AssessmentRequest r) {
		AssessmentOutcome outcome = r.getOutcome();
		Set<OutcomeSubCondition> subConditions = r.getOutcomeSubConditions() == null ? Set.of()
				: r.getOutcomeSubConditions();
		boolean needsSubCondition = outcome == AssessmentOutcome.EPTB || outcome == AssessmentOutcome.OTHER_RESPIRATORY;
		if (needsSubCondition && subConditions.isEmpty()) {
			return SUB_CONDITION_REQUIRED;
		}
		for (OutcomeSubCondition subCondition : subConditions) {
			if (subCondition.getOutcome() != outcome) {
				return SUB_CONDITION_NOT_OF_OUTCOME;
			}
		}
		if (outcome == AssessmentOutcome.OTHER_NON_RESPIRATORY) {
			String text = blank(r.getOtherNonRespiratoryCondition()) ? "" : r.getOtherNonRespiratoryCondition().trim();
			if (text.length() < OTHER_NON_RESPIRATORY_MIN || text.length() > OTHER_NON_RESPIRATORY_MAX) {
				return OTHER_NON_RESPIRATORY_REQUIRED;
			}
		}
		return null;
	}

	/**
	 * What a submit does to the case, worked out from the form as sent:
	 * <ol>
	 * <li>"Refer to higher centre" advised: status REFER_HC, no retests.</li>
	 * <li>CXR quality not adequate: a pregnant woman or a child is completed without a repeat X-ray; anyone else
	 * goes to Re-review and the camp repeats the X-ray.</li>
	 * <li>A pregnant woman or a child whose only advice is Repeat CXR (no repeat X-ray may be asked): completed with
	 * a remark, except with Further evaluation required, which always stays in Re-review.</li>
	 * <li>Advice NAAT, Repeat CXR or Other investigations, whatever the outcome: Re-review, with a NAAT retest for
	 * NAAT and an X-ray retest for Repeat CXR (never for a pregnant woman or a child).</li>
	 * <li>None of that advice (None, or nothing ticked): by outcome. Inconclusive and Further evaluation required go
	 * to Re-review without retests; any other outcome completes the case.</li>
	 * </ol>
	 */
	public static AssessmentDecision decide(AssessmentRequest r, NoXrayRetestReason noXrayRetest) {
		Set<AssessmentAdvice> advice = r.getAdvice() == null ? Set.of() : r.getAdvice();
		String remarks = blank(r.getRemarks()) ? null : r.getRemarks().trim();
		// Referred to a higher centre: its own status, whatever else is on the form.
		if (advice.contains(AssessmentAdvice.REFER_HIGHER_CENTRE)) {
			return new AssessmentDecision(CaseStatus.REFER_HC, List.of(), remarks);
		}
		// Inadequate CXR of a pregnant woman or a child aged 3 to 13: completed, no outcome, no repeat X-ray.
		if (inadequateCxr(r) && noXrayRetest != null) {
			String remark = noXrayRetest == NoXrayRetestReason.PREGNANT ? NO_REPEAT_PREGNANT_REMARK
					: NO_REPEAT_CHILD_REMARK;
			return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), withDoctorsRemark(remark, r));
		}
		// Inadequate CXR of anyone else: Re-review, and the camp repeats the X-ray.
		if (inadequateCxr(r)) {
			return new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY),
					withDoctorsRemark(INADEQUATE_CXR_REMARK, r));
		}
		boolean furtherEvaluation = r.getOutcome() == AssessmentOutcome.FURTHER_EVALUATION_REQUIRED;
		// A pregnant woman or a child aged 3 to 13 gets no repeat X-ray. When Repeat CXR was the only advice, nothing
		// is left to wait for, so the case is completed. Further evaluation always stays in Re-review.
		boolean noRepeatXray = noXrayRetest != null;
		boolean onlyRepeatCxr = advice.size() == 1 && advice.contains(AssessmentAdvice.REPEAT_CXR);
		if (noRepeatXray && onlyRepeatCxr && !furtherEvaluation) {
			String remark = noXrayRetest == NoXrayRetestReason.PREGNANT ? REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK
					: REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK;
			return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), withDoctorsRemark(remark, r));
		}
		// Advice that asks for something: the case waits in Re-review, whatever the outcome.
		boolean asksForMore = advice.contains(AssessmentAdvice.NAAT) || advice.contains(AssessmentAdvice.REPEAT_CXR)
				|| advice.contains(AssessmentAdvice.OTHER_INVESTIGATIONS);
		if (asksForMore) {
			List<RetestTestType> retests = new ArrayList<>();
			if (advice.contains(AssessmentAdvice.REPEAT_CXR) && !noRepeatXray) {
				retests.add(RetestTestType.XRAY);
			}
			if (advice.contains(AssessmentAdvice.NAAT)) {
				retests.add(RetestTestType.NAAT);
			}
			return new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.copyOf(retests), remarks);
		}
		// No such advice (None, or nothing ticked): the outcome decides.
		boolean inconclusive = r.getOutcome() == AssessmentOutcome.INCONCLUSIVE;
		if (inconclusive || furtherEvaluation) {
			return new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.of(), remarks);
		}
		return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), remarks);
	}

	/** The set remark, then the doctor's own remark (if any) after a full stop. */
	private static String withDoctorsRemark(String remark, AssessmentRequest r) {
		return blank(r.getRemarks()) ? remark : remark + ". " + r.getRemarks().trim();
	}

	/** The doctor marked the CXR quality as not adequate (also when the case has no X-ray result). */
	private static boolean inadequateCxr(AssessmentRequest r) {
		return Boolean.FALSE.equals(r.getCxrQualityAdequate());
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}
}
