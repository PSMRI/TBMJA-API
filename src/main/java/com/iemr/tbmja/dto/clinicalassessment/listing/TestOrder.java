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
package com.iemr.tbmja.dto.clinicalassessment.listing;

import java.time.LocalDateTime;

import com.iemr.tbmja.data.enums.RetestTestType;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One X-ray or NAAT device order of a beneficiary that is still waiting or already has a result (a closed order
 * without a result is not counted). Used to fill a retest request's OrderID when the camp orders the retest.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TestOrder {

	private RetestTestType test;

	/** tb_diagnostic_order.external_order_id */
	private String orderID;

	/** when the order was created at the camp */
	private LocalDateTime orderedAt;
}
