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

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What one record says about one test, for example "the app row of 20 Nov says X-ray ABNORMAL".
 * {@code S} is the kind of state: {@link XrayState} for the X-ray, {@link NaatState} for the NAAT.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Reading<S> {

	/** the test state the record shows */
	private S state;

	/** when the record was made */
	private LocalDateTime at;

	/** the camp of the record */
	private Integer vanID;

	/** true for a device order or result, false for an app row */
	private boolean fromDevice;

	/** true for a real result (not PENDING or NOT_DONE) */
	private boolean isResult;
}
