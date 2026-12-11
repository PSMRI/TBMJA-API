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

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;

/**
 * Maps the result texts written by the camp app and the X-ray / Truenat devices to one value
 * Case and spaces are ignored. An empty result means "no result yet". A text not
 * known here is logged as a warning and also treated as "no result yet" until it is added.
 */
public final class ResultValues {
	private static final Logger logger = LoggerFactory.getLogger(ResultValues.class);

	private static final Map<String, XrayState> XRAY = Map.of(
			"tbpresumptive", XrayState.ABNORMAL,
			"positive", XrayState.ABNORMAL,
			"abnormal", XrayState.ABNORMAL,
			"abnormalbutnottbpresumptive", XrayState.ABNORMAL,
			"normal", XrayState.NORMAL,
			"negative", XrayState.NORMAL,
			// FLW-API's text when the X-ray AI could not read the X-ray (the order is CLOSED, images are kept).
			"aiinvalidresult", XrayState.INVALID);

	private static final Map<String, NaatState> NAAT = Map.of(
			"mtbdetected", NaatState.POSITIVE,
			"positive", NaatState.POSITIVE,
			"tbpositive", NaatState.POSITIVE,
			"drtb", NaatState.POSITIVE,
			// The Stop TB app's TrueNat result (tb_stoptb_diagnostics.truenat_result).
			"detected", NaatState.POSITIVE,
			"mtbnotdetected", NaatState.NEGATIVE,
			"negative", NaatState.NEGATIVE,
			"tbnegative", NaatState.NEGATIVE,
			"notdetected", NaatState.NEGATIVE);

	/** Known texts that mean the test gave no usable result yet. */
	private static final Set<String> XRAY_NO_RESULT = Set.of("cadpending", "error-2");
	private static final Set<String> NAAT_NO_RESULT = Set.of("indeterminate", "error-2");

	private ResultValues() {
	}

	/** ABNORMAL, NORMAL or INVALID (AI could not read it), or empty when there is no usable result. */
	public static Optional<XrayState> xray(String result) {
		return lookup(result, XRAY, XRAY_NO_RESULT, "X-ray");
	}

	/** POSITIVE or NEGATIVE, or empty when there is no usable result. */
	public static Optional<NaatState> naat(String result) {
		return lookup(result, NAAT, NAAT_NO_RESULT, "NAAT");
	}

	private static <T> Optional<T> lookup(String result, Map<String, T> known, Set<String> noResult,
			String test) {
		String key = normalise(result);
		if (key.isEmpty() || noResult.contains(key)) {
			return Optional.empty();
		}
		T value = known.get(key);
		if (value == null) {
			logger.warn("Unknown {} result text '{}', treated as no result", test, result);
		}
		return Optional.ofNullable(value);
	}

	private static String normalise(String result) {
		return result == null ? "" : result.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
	}
}
