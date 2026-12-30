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

import java.time.LocalDate;

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What the listing rules need to know about one beneficiary, built by the listing job from the latest
 * screening, the latest app tests and the latest device results (the newer of app and device wins per test).
 */
@Data
@NoArgsConstructor
public class Evidence {

	/** latest X-ray state; null is treated as NOT_DONE */
	private XrayState xray;

	/** latest NAAT state; null is treated as NOT_DONE */
	private NaatState naat;

	/** has TB symptoms at the latest screening */
	private boolean symptomatic;

	/** any risk factor: TB history, TB in household, smoking, COPD, HIV, diabetes, key population */
	private boolean riskFactor;

	/** from db_identity; null when unknown (then never a child) */
	private LocalDate dateOfBirth;

	/** camp of the newest record used; null when the records have no camp */
	private Integer vanID;

	/** the latest screening has the key population answer "PREGNANCY"; not a listing rule, kept on the case */
	private boolean pregnant;

	/** a government-machine test is waiting for its result and has documents (listing rule D) */
	private boolean govtTestAwaitingResult;

	public Evidence(XrayState xray, NaatState naat, boolean symptomatic, boolean riskFactor, LocalDate dateOfBirth,
			Integer vanID) {
		xray = xray == null ? XrayState.NOT_DONE : xray;
		naat = naat == null ? NaatState.NOT_DONE : naat;
		this.xray = xray;
		this.naat = naat;
		this.symptomatic = symptomatic;
		this.riskFactor = riskFactor;
		this.dateOfBirth = dateOfBirth;
		this.vanID = vanID;
	}
}
