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

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One set of vitals (t_phy_vitals).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VitalsDetails {

	private Long vitalsID;

	private LocalDateTime recordedOn;

	private Long benVisitID;

	private Long visitCode;

	private Double temperature;

	private Integer pulseRate;

	private Integer respiratoryRate;

	private Integer systolicBp;

	private Integer diastolicBp;

	private Integer averageSystolicBp;

	private Integer averageDiastolicBp;

	private String bloodPressureStatus;

	private Double bloodGlucoseFasting;

	private Double bloodGlucoseRandom;

	private Double bloodGlucose2hrPp;

	private String diabeticStatus;

	private String spo2;

	private Double hemoglobin;
}
