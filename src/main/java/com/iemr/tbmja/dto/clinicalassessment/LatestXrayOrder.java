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
package com.iemr.tbmja.dto.clinicalassessment;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A beneficiary's latest chest X-ray order, with its result row when it has one (CXR Assessment). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LatestXrayOrder {

	private Long orderID;

	private String externalOrderID;

	/** e.g. MANUAL_ENTRY, COMPLETED, CLOSED */
	private String status;

	/** the camp the order belongs to; its result is down-synced there */
	private Integer vanID;

	private Integer parkingPlaceID;

	/** null when the order has no result row yet (e.g. a government X-ray waiting for its result) */
	private Long resultID;
}
