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
package com.iemr.tbmja.data.enums;

/**
 * Sub-conditions of an outcome (multi-select). Each belongs to one outcome: EPTB or OTHER_RESPIRATORY. On submit
 * those two outcomes need at least one of their own sub-conditions, and no other outcome may have any.
 */
public enum OutcomeSubCondition {
	EPTB_LYMPH_NODE(AssessmentOutcome.EPTB),
	EPTB_PLEURAL(AssessmentOutcome.EPTB),
	EPTB_ABDOMINAL(AssessmentOutcome.EPTB),
	EPTB_BONE_JOINT(AssessmentOutcome.EPTB),
	EPTB_CNS(AssessmentOutcome.EPTB),
	EPTB_GENITOURINARY(AssessmentOutcome.EPTB),
	EPTB_OTHER(AssessmentOutcome.EPTB),

	RESP_PNEUMONIA(AssessmentOutcome.OTHER_RESPIRATORY),
	RESP_COPD_EMPHYSEMA(AssessmentOutcome.OTHER_RESPIRATORY),
	RESP_ASTHMA(AssessmentOutcome.OTHER_RESPIRATORY),
	RESP_PLEURAL_DISEASE(AssessmentOutcome.OTHER_RESPIRATORY),
	RESP_SUSPECTED_MALIGNANCY(AssessmentOutcome.OTHER_RESPIRATORY),
	RESP_OTHER(AssessmentOutcome.OTHER_RESPIRATORY);

	/** the outcome this sub-condition belongs to */
	private final AssessmentOutcome outcome;

	OutcomeSubCondition(AssessmentOutcome outcome) {
		this.outcome = outcome;
	}

	public AssessmentOutcome getOutcome() {
		return outcome;
	}
}
