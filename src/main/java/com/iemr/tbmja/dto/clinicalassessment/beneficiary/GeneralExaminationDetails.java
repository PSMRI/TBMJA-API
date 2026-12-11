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
 * One general examination (tb_stoptb_general_examination).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GeneralExaminationDetails {

	private Long examinationID;

	private LocalDateTime examinedOn;

	private Integer vanID;

	private Long visitCode;

	private Integer pulseRate;

	private Integer systolicBp;

	private Integer diastolicBp;

	private Double randomBloodSugar;

	private String pallor;

	private String icterus;

	private String lymphadenopathy;

	private String oedema;

	private String cyanosis;

	private String clubbing;

	private String keyPopulationRiskFactors;

	private String hivStatus;

	private Boolean referralToHwcNeeded;
}
