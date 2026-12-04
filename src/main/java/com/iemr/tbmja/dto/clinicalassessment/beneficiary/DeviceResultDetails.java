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

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A device result (tb_diagnostic_result), with the X-ray or NAAT state the listing rules read from it.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeviceResultDetails {

	private String resultType;

	private String resultSummary;

	private XrayState xrayState;

	private NaatState naatState;

	private String providerStatus;

	private Boolean tbPresence;

	private Double tbConfidence;

	private Boolean drugResistancePresence;

	private LocalDateTime receivedOn;
}
