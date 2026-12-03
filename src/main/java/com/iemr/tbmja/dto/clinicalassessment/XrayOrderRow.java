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

/** A device order found by its external order ID, with the ID of its result row (null when it has no result). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class XrayOrderRow {

	/** tb_diagnostic_order.id */
	private Long orderID;

	/** the beneficiary's AMRIT ID */
	private Long beneficiaryID;

	/** XRAY_CHEST for a chest X-ray */
	private String orderType;

	private Long visitCode;

	/** tb_diagnostic_result.id of the order; null when no result has come yet */
	private Long resultID;
}
