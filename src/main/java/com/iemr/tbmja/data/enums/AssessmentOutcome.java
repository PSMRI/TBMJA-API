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
 * Outcome chosen by the doctor on the assessment form (single select). The first four are the old form's; the rest
 * were added with the new form. Only INCONCLUSIVE and FURTHER_EVALUATION_REQUIRED send the case to Re-review.
 */
public enum AssessmentOutcome {
	NORMAL, SUGGESTIVE_OF_TB, NOT_SUGGESTIVE_OF_TB, INCONCLUSIVE,
	NO_SIGNIFICANT_ABNORMALITY, PULMONARY_TB, EPTB, PULMONARY_AND_EPTB,
	OTHER_RESPIRATORY, OTHER_NON_RESPIRATORY, FURTHER_EVALUATION_REQUIRED
}
