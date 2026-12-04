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
 * One TB screening (tb_screening): symptoms, risk factors and referral. A null flag means not answered.
 * {@code otherSymptomsDetails} is what the health worker typed for "Others"; null when Others is not Yes or
 * the app version did not send it.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ScreeningDetails {

	private Long screeningID;

	private LocalDateTime visitDate;

	private Integer vanID;

	private Long visitCode;

	private String symptomatic;

	private Boolean coughMoreThan2Weeks;

	private Boolean feverMoreThan2Weeks;

	private Boolean bloodInSputum;

	private Boolean weightLoss;

	private Boolean nightSweats;

	private Boolean riseOfFever;

	private Boolean lossOfAppetite;

	private Boolean chestPain;

	private Boolean shortnessOfBreath;

	private Boolean fatigue;

	private Boolean failureToGainWeight;

	private Boolean decreasedActivityOrPlayfulness;

	private Boolean otherSymptoms;

	private String otherSymptomsDetails;

	private Boolean historyOfTb;

	private Boolean tbInLastFiveYears;

	private Boolean takingAntiTbDrugs;

	private Boolean familyMemberWithTb;

	private Boolean contactWithTbPatient;

	private Boolean tobaccoUser;

	private Boolean diabetic;

	private String keyPopulationRiskFactors;

	private String hivStatus;

	private Boolean referredForChestXray;

	private Boolean referredForSputumCollection;

	private String sputumSampleSubmittedAt;

	private Boolean recommendedForTruenat;

	private Boolean recommendedForLiquidCulture;

	private String testDenialReasons;
}
