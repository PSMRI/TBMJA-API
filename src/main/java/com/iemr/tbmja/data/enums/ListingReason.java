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

/** Why a beneficiary is on the doctor's list. A case can have several. */
public enum ListingReason {
	/** A: abnormal X-ray, NAAT negative or not done. */
	ABNORMAL_CXR,
	/** B: no X-ray, symptomatic or a risk factor, NAAT negative or not done. */
	NO_CXR_HIGH_RISK,
	/** C: child aged 3 to 14. */
	CHILD,
	/** D: the X-ray AI result is invalid, NAAT negative or not done. */
	AI_INVALID_CXR
}
