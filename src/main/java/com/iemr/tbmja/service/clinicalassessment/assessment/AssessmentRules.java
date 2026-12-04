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
import java.util.Set;

import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

/**
 * The assessment form rules of PRD 1 ("C. Clinical Assessment Form"). No database
 * access.
 * <ul>
 * <li>{@link #validate} lists everything wrong with a submit.</li>
 * <li>{@link #decide} says what the submit does to the case: new status, retests for the camp, remarks.</li>
 * </ul>
 * Decisions taken with the product owner (2026-11-26): an outcome is required even when there is no X-ray, and
 * "Referred to a specialist or higher centre" completes the case even when NAAT or Repeat X-ray is also ticked
 * (those are recorded, no retest is sent).
 */
public final class AssessmentRules {

	/** Remark the PRD sets when the X-ray quality is not adequate. */
	public static final String INADEQUATE_CXR_REMARK = "Quality of CXR is inadequate and needs to get CXR done again";
	/** Remark of an inadequate CXR that completes the case without a repeat X-ray (pregnant woman / child). */
	public static final String NO_REPEAT_PREGNANT_REMARK = "CXR inadequate, no repeat (pregnancy)";
	public static final String NO_REPEAT_CHILD_REMARK = "CXR inadequate, no repeat (child aged 3 to 13)";
	static final String PREGNANT_CXR_CANNOT_BE_ADEQUATE = "This case is of a pregnant woman, so the CXR interpretation "
			+ "cannot be recorded. Please mark the CXR quality as not adequate.";
	static final String CHILD_CXR_CANNOT_BE_ADEQUATE = "This case is of a child aged 3 to 13 years, so the CXR "
			+ "interpretation cannot be recorded. Please mark the CXR quality as not adequate.";
	static final String XRAY_ORDER_REQUIRED = "xrayExternalOrderID is required when the CXR quality is adequate.";
	/** X-ray result values written to tb_diagnostic_result for the doctor's outcome (the values the X-ray AI uses). */
	public static final String XRAY_RESULT_NORMAL = "Normal";
	public static final String XRAY_RESULT_TB_PRESUMPTIVE = "TB Presumptive";
	public static final String XRAY_RESULT_ABNORMAL_NOT_TB = "Abnormal but not TB Presumptive";
	static final int NOTES_MIN = 10;
	static final int REMARKS_MAX = 200;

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
	 * Every rule the submitted form breaks, in plain words; empty when it can be submitted.
	 *
	 * @param cxrAvailable       the case has an X-ray result (section 2 of the form is enabled)
	 * @param noXrayRetest       PREGNANT or CHILD when no repeat X-ray may be asked; null otherwise
	 * @param earliestAllowed    the latest of the screening, X-ray and NAAT dates; null when unknown
	 */
	public static List<String> validate(AssessmentRequest r, boolean cxrAvailable, NoXrayRetestReason noXrayRetest,
			LocalDate today, LocalDate earliestAllowed) {
		List<String> errors = new ArrayList<>();
		Set<AssessmentAdvice> advice = r.getAdvice() == null ? Set.of() : r.getAdvice();

		if (r.getAssessmentDate() == null) {
			errors.add("Assessment date is required.");
		} else if (r.getAssessmentDate().isAfter(today)) {
			errors.add("Assessment date cannot be after today.");
		} else if (earliestAllowed != null && r.getAssessmentDate().isBefore(earliestAllowed)) {
			errors.add("Assessment date cannot be before the latest screening or test date (" + earliestAllowed + ").");
		}

		if (cxrAvailable && r.getCxrQualityAdequate() == null) {
			errors.add("Please answer whether the quality of the CXR is adequate.");
		}
		// A pregnant woman or a child aged 3 to 13: the CXR cannot be marked adequate (no interpretation).
		if (cxrAvailable && Boolean.TRUE.equals(r.getCxrQualityAdequate()) && noXrayRetest != null) {
			errors.add(noXrayRetest == NoXrayRetestReason.PREGNANT ? PREGNANT_CXR_CANNOT_BE_ADEQUATE
					: CHILD_CXR_CANNOT_BE_ADEQUATE);
			return errors;
		}
		if (!cxrAvailable && (Boolean.TRUE.equals(r.getCxrQualityAdequate()) || !blank(r.getCxrInterpretation()))) {
			errors.add("CXR not available: the CXR quality and interpretation cannot be filled.");
		}
		// An adequate CXR: the X-ray order the doctor read, so the reading can be written to its result.
		if (cxrAvailable && Boolean.TRUE.equals(r.getCxrQualityAdequate()) && blank(r.getXrayExternalOrderID())) {
			errors.add(XRAY_ORDER_REQUIRED);
		}

		if (inadequateCxr(r)) {
			if (!blank(r.getCxrInterpretation()) || !blank(r.getClinicalNotes()) || r.getOutcome() != null
					|| !advice.isEmpty() || !blank(r.getOtherInvestigationDetails())) {
				errors.add("When the CXR quality is not adequate, only remarks can be filled.");
			}
			int room = REMARKS_MAX - INADEQUATE_CXR_REMARK.length() - 2;
			if (!blank(r.getRemarks()) && r.getRemarks().trim().length() > room) {
				errors.add("Remarks can be at most " + room + " characters when the CXR quality is not adequate.");
			}
			return errors;
		}

		if (cxrAvailable && blank(r.getCxrInterpretation())) {
			errors.add("Clinical interpretation of CXR is required.");
		}
		if (blank(r.getClinicalNotes()) || r.getClinicalNotes().trim().length() < NOTES_MIN) {
			errors.add("Clinical assessment notes are required (at least " + NOTES_MIN + " characters).");
		}
		if (r.getOutcome() == null) {
			errors.add("Assessment outcome is required.");
		} else if (r.getOutcome() == AssessmentOutcome.INCONCLUSIVE && advice.isEmpty()) {
			errors.add("Select at least one recommended advice for an inconclusive assessment.");
		} else if (r.getOutcome() != AssessmentOutcome.INCONCLUSIVE && !advice.isEmpty()) {
			errors.add("Recommended advice is only for an inconclusive assessment.");
		}
		if (advice.contains(AssessmentAdvice.OTHER_INVESTIGATIONS) && blank(r.getOtherInvestigationDetails())) {
			errors.add("Other investigation details are required.");
		}
		if (!advice.contains(AssessmentAdvice.OTHER_INVESTIGATIONS) && !blank(r.getOtherInvestigationDetails())) {
			errors.add("Other investigation details are only for the advice 'Other investigations'.");
		}
		return errors;
	}

	/** What a valid submit does to the case. */
	public static AssessmentDecision decide(AssessmentRequest r, NoXrayRetestReason noXrayRetest) {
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
		String remarks = blank(r.getRemarks()) ? null : r.getRemarks().trim();
		if (r.getOutcome() != AssessmentOutcome.INCONCLUSIVE) {
			return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), remarks);
		}
		Set<AssessmentAdvice> advice = r.getAdvice() == null ? Set.of() : r.getAdvice();
		if (advice.contains(AssessmentAdvice.REFER_HIGHER_CENTRE)) {
			return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), remarks);
		}
		List<RetestTestType> retests = new ArrayList<>();
		if (advice.contains(AssessmentAdvice.REPEAT_CXR)) {
			retests.add(RetestTestType.XRAY);
		}
		if (advice.contains(AssessmentAdvice.NAAT)) {
			retests.add(RetestTestType.NAAT);
		}
		return new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.copyOf(retests), remarks);
	}

	/**
	 * The X-ray result that records the doctor's outcome: Normal, TB Presumptive or "Abnormal but not TB
	 * Presumptive". Null for INCONCLUSIVE (or no outcome): the result is left as it is.
	 */
	public static String xrayResultFor(AssessmentOutcome outcome) {
		if (outcome == AssessmentOutcome.NORMAL) {
			return XRAY_RESULT_NORMAL;
		}
		if (outcome == AssessmentOutcome.SUGGESTIVE_OF_TB) {
			return XRAY_RESULT_TB_PRESUMPTIVE;
		}
		if (outcome == AssessmentOutcome.NOT_SUGGESTIVE_OF_TB) {
			return XRAY_RESULT_ABNORMAL_NOT_TB;
		}
		return null;
	}

	/** The set remark, then the doctor's own remark (if any) after a full stop. */
	private static String withDoctorsRemark(String remark, AssessmentRequest r) {
		return blank(r.getRemarks()) ? remark : remark + ". " + r.getRemarks().trim();
	}

	/**
	 * The doctor marked the CXR quality as not adequate. Taken as it is even when the case has no X-ray result: the
	 * form then needs only remarks, and the case gets the "not adequate" decision.
	 */
	private static boolean inadequateCxr(AssessmentRequest r) {
		return Boolean.FALSE.equals(r.getCxrQualityAdequate());
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}
}
