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

import java.time.LocalDate;
import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One TB treatment record of a confirmed case (tb_confirmed_cases).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TbConfirmedDetails {

	private Long confirmedID;

	private String regimenType;

	private LocalDate treatmentStartDate;

	private LocalDate expectedTreatmentCompletionDate;

	private LocalDate followUpDate;

	private String monthlyFollowUpDone;

	private String adherenceToMedicines;

	private Boolean anyDiscomfort;

	private Boolean treatmentCompleted;

	private LocalDate actualTreatmentCompletionDate;

	private String treatmentOutcome;

	private String reasonForNotCompleting;

	private LocalDate dateOfDeath;

	private String placeOfDeath;

	private String reasonForDeath;

	private String remarks;

	private LocalDateTime recordedOn;
}
