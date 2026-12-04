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
 * One real X-ray or NAAT result of a beneficiary (ABNORMAL / NORMAL, POSITIVE / NEGATIVE); a pending test or a
 * sample taken is not a result. Used to close retest requests and to flag new evidence.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TestResult {

	private RetestTestType test;

	/** when the result was recorded */
	private LocalDateTime at;

	/** tb_diagnostic_order.external_order_id for a device result; null for a result entered in the app */
	private String orderID;
}
