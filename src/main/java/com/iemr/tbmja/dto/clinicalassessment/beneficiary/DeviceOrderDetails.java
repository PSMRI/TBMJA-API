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
package com.iemr.tbmja.dto.clinicalassessment.beneficiary;

import java.time.LocalDateTime;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One test sent to a device (tb_diagnostic_order) with its results (one per test: the order's own test, and
 * MDR_RIF after a positive MTB), and the documents the device sent (X-ray image, CAD report, NAAT reports).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeviceOrderDetails {

	private Long orderID;

	private String externalOrderID;

	private String orderType;

	private String status;

	private String provider;

	private Integer vanID;

	private Long visitCode;

	private LocalDateTime orderedOn;

	private String reasonToClose;

	private String errorMessage;

	private List<DeviceResultDetails> results;

	private List<DocumentDetails> documents;
}
