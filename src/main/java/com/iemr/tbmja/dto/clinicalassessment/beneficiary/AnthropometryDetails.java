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
 * One set of body measurements (t_phy_anthropometry).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnthropometryDetails {

	private Long anthropometryID;

	private LocalDateTime recordedOn;

	private Long benVisitID;

	private Long visitCode;

	private Double weightKg;

	private Double heightCm;

	private Double bmi;

	private Double headCircumferenceCm;

	private Double midUpperArmCircumferenceCm;

	private Double waistCircumferenceCm;

	private Double hipCircumferenceCm;

	private Double waistHipRatio;
}
