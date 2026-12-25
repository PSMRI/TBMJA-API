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
 * What a submitted assessment does to its case (PRD 1, "C. Clinical Assessment Form"). No database access. The form
 * itself is not checked here: the UI makes the fields required, and the backend saves what it sends.
 * <ul>
 * <li>{@link #decide}: the new status, the retests for the camp and the remarks.</li>
 * <li>{@link #noXrayRetestReason}: a pregnant woman or a child aged 3 to 13 gets no repeat X-ray (not for an
 * inadequate CXR, not for Repeat CXR advice).</li>
 * <li>{@link #remarksTooLong}: the only check, so the saved remark fits in its column.</li>
 * </ul>
 * Decision taken with the product owner (2026-11-26): "Referred to a specialist or higher centre" completes the case
 * even when NAAT or Repeat X-ray is also ticked (those are recorded, no retest is sent).
 */
public final class AssessmentRules {

	/** Remark the PRD sets when the X-ray quality is not adequate. */
	public static final String INADEQUATE_CXR_REMARK = "Quality of CXR is inadequate and needs to get CXR done again";
	/** Remark of an inadequate CXR that completes the case without a repeat X-ray (pregnant woman / child). */
	public static final String NO_REPEAT_PREGNANT_REMARK = "CXR inadequate, no repeat (pregnancy)";
	public static final String NO_REPEAT_CHILD_REMARK = "CXR inadequate, no repeat (child aged 3 to 13)";
	/**
	 * Remark of an inconclusive assessment whose only advice is Repeat CXR, for a pregnant woman or a child: no
	 * repeat X-ray may be asked, so the case is completed.
	 */
	public static final String REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK = "Repeat CXR not advised (pregnancy)";
	public static final String REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK = "Repeat CXR not advised (child aged 3 to 13)";
	/** Size of t_clinical_assessment.Remarks. */
	static final int REMARKS_MAX = 200;
	public static final String REMARKS_TOO_LONG = "Remarks are too long: together with the remark the system adds, "
			+ "they must fit in " + REMARKS_MAX + " characters.";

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
	 * the decision puts a fixed remark in front of the doctor's; the UI cannot know about that, so this is the only
	 * check on a submit's form.
	 */
	public static boolean remarksTooLong(AssessmentDecision decision) {
		return decision.getRemarks() != null && decision.getRemarks().length() > REMARKS_MAX;
	}

	/**
	 * What a submit does to the case, worked out from the form as sent:
	 * <ol>
	 * <li>CXR quality not adequate: a pregnant woman or a child is completed without a repeat X-ray; anyone else
	 * goes to Re-review and the camp repeats the X-ray.</li>
	 * <li>Otherwise by outcome: Normal, Suggestive or Not suggestive of TB completes the case.</li>
	 * <li>Inconclusive: "Refer to higher centre" completes it; else Re-review, with a retest for Repeat CXR and for
	 * NAAT when ticked. A pregnant woman or a child never gets the Repeat CXR retest; when Repeat CXR was her only
	 * advice, the case is completed instead.</li>
	 * </ol>
	 */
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
		// A pregnant woman or a child aged 3 to 13 gets no repeat X-ray. When Repeat CXR was the only advice,
		// nothing is left to wait for, so the case is completed.
		boolean noRepeatXray = noXrayRetest != null;
		boolean onlyRepeatCxr = advice.size() == 1 && advice.contains(AssessmentAdvice.REPEAT_CXR);
		if (noRepeatXray && onlyRepeatCxr) {
			String remark = noXrayRetest == NoXrayRetestReason.PREGNANT ? REPEAT_CXR_NOT_ALLOWED_PREGNANT_REMARK
					: REPEAT_CXR_NOT_ALLOWED_CHILD_REMARK;
			return new AssessmentDecision(CaseStatus.COMPLETED, List.of(), withDoctorsRemark(remark, r));
		}
		List<RetestTestType> retests = new ArrayList<>();
		if (advice.contains(AssessmentAdvice.REPEAT_CXR) && !noRepeatXray) {
			retests.add(RetestTestType.XRAY);
		}
		if (advice.contains(AssessmentAdvice.NAAT)) {
			retests.add(RetestTestType.NAAT);
		}
		return new AssessmentDecision(CaseStatus.PENDING_RE_REVIEW, List.copyOf(retests), remarks);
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
