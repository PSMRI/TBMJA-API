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

/** Why a beneficiary is not on the doctor's list. */
public enum NotListedReason {
	/** Confirmed TB; the existing confirmed flow handles them. */
	NAAT_POSITIVE,
	/** No camp on the records, so no doctor to send the case to. */
	NO_CAMP,
	/** An X-ray or NAAT result is still awaited; checked again when it arrives. */
	RESULT_PENDING,
	/** None of the reasons applies. */
	NOT_ELIGIBLE
}
