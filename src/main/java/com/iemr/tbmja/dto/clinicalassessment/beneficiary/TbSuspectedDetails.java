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
 * One TB suspected record (tb_suspected): sputum, X-ray, NAAT, MDR/RIF and liquid culture outcomes and
 * whether TB was confirmed.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TbSuspectedDetails {

	private Long suspectedID;

	private LocalDateTime visitDate;

	private String visitLabel;

	private Integer vanID;

	private Long visitCode;

	private String reasonForSuspicion;

	private String typeOfTbCase;

	private Boolean referred;

	private Boolean sputumCollected;

	private String sputumSubmitted;

	private String sputumTestResult;

	private String reasonForRefusalSputum;

	private Boolean chestXrayDone;

	private String chestXrayResult;

	private String reasonForRefusalXray;

	private String reasonForRefusalMtb;

	private String mdrRifResult;

	private String reasonForRefusalMdrRif;

	private Boolean liquidCultureConducted;

	private String liquidCultureResult;

	private Boolean tbConfirmed;

	private Boolean drtbConfirmed;

	private String referralFacility;

	private String nikshayID;

	private String followUps;
}
