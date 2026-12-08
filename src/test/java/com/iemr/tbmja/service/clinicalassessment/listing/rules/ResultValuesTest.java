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
package com.iemr.tbmja.service.clinicalassessment.listing.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

class ResultValuesTest {

	@ParameterizedTest
	@CsvSource({ "TB Presumptive, ABNORMAL", "Positive, ABNORMAL", "Abnormal, ABNORMAL",
			"Abnormal but not TB Presumptive, ABNORMAL", "Normal, NORMAL", "Negative, NORMAL",
			"'  tb   PRESUMPTIVE ', ABNORMAL", "NORMAL, NORMAL", "AI Invalid Result, INVALID",
			"'ai  INVALID result ', INVALID" })
	void xrayTexts(String text, XrayState expected) {
		assertEquals(Optional.of(expected), ResultValues.xray(text));
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "   ", "CAD Pending", "Error-2", "Something new" })
	void xrayWithoutUsableResult(String text) {
		assertEquals(Optional.empty(), ResultValues.xray(text));
	}

	@ParameterizedTest
	@CsvSource({ "MTB detected, POSITIVE", "Positive, POSITIVE", "TB Positive, POSITIVE", "DR TB, POSITIVE",
			"MTB not detected, NEGATIVE", "Negative, NEGATIVE", "TB Negative, NEGATIVE",
			"'mtb  NOT detected', NEGATIVE", "Detected, POSITIVE", "Not Detected, NEGATIVE" })
	void naatTexts(String text, NaatState expected) {
		assertEquals(Optional.of(expected), ResultValues.naat(text));
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = { "Indeterminate", "Error-2", "Something new" })
	void naatWithoutUsableResult(String text) {
		assertEquals(Optional.empty(), ResultValues.naat(text));
	}
}
