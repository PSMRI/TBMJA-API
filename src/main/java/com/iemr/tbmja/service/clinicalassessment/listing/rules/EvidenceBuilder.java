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

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.HIV_POSITIVE_ANSWERS;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.NAAT_ORDER_TYPES;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.NO_KEY_POPULATION_ANSWERS;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.OPEN_ORDER_STATUSES;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.XRAY_ORDER_TYPE;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.dto.clinicalassessment.listing.AppTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.BeneficiaryEvidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.DeviceTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.Evidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.ScreeningRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestOrder;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestResult;
import com.iemr.tbmja.dto.clinicalassessment.listing.Reading;

/**
 * Builds a beneficiary's {@link BeneficiaryEvidence} from their records. No database
 * access.
 *
 * <ul>
 * <li>App tests: the latest visit row that says anything about the test.</li>
 * <li>Device tests: each order gives its result, or PENDING while the order is open.</li>
 * <li>For each test the newer of the app and the device wins; on the same time a result beats PENDING and
 * the device beats the app.</li>
 * <li>An X-ray the AI could not read (INVALID) is not hidden by a newer PENDING (FLW-API's automatic new order,
 * or an app row that only says "referred"); only a newer result or NOT_DONE replaces it.</li>
 * <li>Symptoms and risk factors come from the latest screening.</li>
 * <li>The camp is the camp of the newest record used.</li>
 * </ul>
 */
public final class EvidenceBuilder {

	/** Sorts test results from the oldest to the newest (results without a time first). */
	private static final Comparator<TestResult> OLDEST_FIRST = Comparator.comparing(TestResult::getAt,
			Comparator.nullsFirst(Comparator.naturalOrder()));

	private EvidenceBuilder() {
	}


	/**
	 * @param screenings  the beneficiary's screenings, latest first
	 * @param appTests    the beneficiary's app test rows, latest visit first
	 * @param deviceTests the beneficiary's X-ray and NAAT device orders, any order
	 * @param dateOfBirth from db_identity; null when unknown
	 */
	public static BeneficiaryEvidence build(List<ScreeningRecord> screenings, List<AppTestRecord> appTests,
			List<DeviceTestRecord> deviceTests, LocalDate dateOfBirth) {
		ScreeningRecord latestScreening = screenings.isEmpty() ? null : screenings.get(0);
		AppTestRecord latestAppTest = appTests.isEmpty() ? null : appTests.get(0);

		// For each test, take the newer of what the app says and what the devices say.
		Reading<XrayState> xray = newer(latestAppXray(appTests), latestDeviceXray(deviceTests));
		xray = keepInvalidXray(xray, appTests, deviceTests);
		Reading<NaatState> naat = newer(latestAppNaat(appTests), latestDeviceNaat(deviceTests));

		// The newest record of all (X-ray, NAAT or screening) decides the camp and the evidence time.
		Reading<?> newestRecord = newestOf(xray, naat, screeningReading(latestScreening));

		XrayState xrayState = xray == null ? null : xray.getState();
		NaatState naatState = naat == null ? null : naat.getState();
		boolean symptomatic = latestScreening != null && symptomatic(latestScreening);
		boolean riskFactor = latestScreening != null && riskFactor(latestScreening);
		Integer campID = newestRecord == null ? null : newestRecord.getVanID();
		Evidence evidence = new Evidence(xrayState, naatState, symptomatic, riskFactor, dateOfBirth, campID);
		evidence.setPregnant(latestScreening != null && pregnant(latestScreening));

		Long latestScreeningID = latestScreening == null ? null : latestScreening.getId();
		Long latestAppTestID = latestAppTest == null ? null : latestAppTest.getId();
		LocalDateTime newestRecordTime = newestRecord == null ? null : newestRecord.getAt();
		return new BeneficiaryEvidence(evidence, latestScreeningID, latestAppTestID,
				serviceLine(latestScreening, latestAppTest), newestRecordTime, null, results(appTests, deviceTests),
				orders(deviceTests));
	}

	/**
	 * The X-ray and NAAT device orders that are still waiting or have a result, oldest first. A closed or failed
	 * order without a result is left out: the test was not done.
	 */
	static List<TestOrder> orders(List<DeviceTestRecord> deviceTests) {
		List<TestOrder> orders = new ArrayList<>();
		for (DeviceTestRecord order : deviceTests) {
			boolean counts = order.isHasResult() || isOpen(order);
			if (!counts) {
				continue;
			}
			if (XRAY_ORDER_TYPE.equals(order.getOrderType())) {
				orders.add(new TestOrder(RetestTestType.XRAY, order.getOrderID(), order.getOrderedAt()));
			}
			if (NAAT_ORDER_TYPES.contains(order.getOrderType())) {
				orders.add(new TestOrder(RetestTestType.NAAT, order.getOrderID(), order.getOrderedAt()));
			}
		}
		orders.sort(Comparator.comparing(TestOrder::getOrderedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
		return orders;
	}

	/**
	 * Every real X-ray and NAAT result (app rows and device results), oldest first. A pending test, a sample taken
	 * or an unusable result text ("CAD Pending", "Indeterminate", "AI Invalid Result") is not a result.
	 */
	static List<TestResult> results(List<AppTestRecord> appTests, List<DeviceTestRecord> deviceTests) {
		List<TestResult> results = new ArrayList<>();

		for (AppTestRecord row : appTests) {
			if (isResult(appXray(row))) {
				results.add(new TestResult(RetestTestType.XRAY, row.getRecordedAt(), null));
			}
			if (isResult(appNaat(row))) {
				results.add(new TestResult(RetestTestType.NAAT, row.getRecordedAt(), null));
			}
		}

		for (DeviceTestRecord order : deviceTests) {
			if (!order.isHasResult()) {
				continue;
			}
			LocalDateTime resultTime = resultTime(order);
			boolean xrayOrder = XRAY_ORDER_TYPE.equals(order.getOrderType());
			boolean naatOrder = NAAT_ORDER_TYPES.contains(order.getOrderType());
			if (xrayOrder && isResult(ResultValues.xray(order.getResultSummary()).orElse(null))) {
				results.add(new TestResult(RetestTestType.XRAY, resultTime, order.getOrderID()));
			}
			if (naatOrder && ResultValues.naat(order.getResultSummary()).isPresent()) {
				results.add(new TestResult(RetestTestType.NAAT, resultTime, order.getOrderID()));
			}
		}

		results.sort(OLDEST_FIRST);
		return results;
	}

	/**
	 * When the newest X-ray reading is PENDING but the X-ray before it was INVALID, the INVALID one is kept, so the
	 * doctor sees the person while the new X-ray is awaited. Otherwise {@code newest} is returned as it is.
	 */
	static Reading<XrayState> keepInvalidXray(Reading<XrayState> newest, List<AppTestRecord> appTests,
			List<DeviceTestRecord> deviceTests) {
		boolean newestIsPending = newest != null && newest.getState() == XrayState.PENDING;
		if (!newestIsPending) {
			return newest;
		}
		Reading<XrayState> lastFinished = newer(latestFinishedAppXray(appTests), latestFinishedDeviceXray(deviceTests));
		boolean lastFinishedIsInvalid = lastFinished != null && lastFinished.getState() == XrayState.INVALID;
		if (lastFinishedIsInvalid) {
			return lastFinished;
		}
		return newest;
	}

	/** Symptomatic when any symptom is ticked, or the screening answered "Yes" to symptomatic. */
	static boolean symptomatic(ScreeningRecord screening) {
		if (screening.isAnySymptom()) {
			return true;
		}
		return "yes".equalsIgnoreCase(trim(screening.getSymptomaticAnswer()));
	}

	/** Any risk factor: a ticked risk flag, a key-population answer other than "none", or HIV positive/reactive. */
	static boolean riskFactor(ScreeningRecord screening) {
		if (screening.isAnyRiskFlag()) {
			return true;
		}
		String keyPopulation = lettersOnly(screening.getKeyPopulationRiskFactors());
		if (!NO_KEY_POPULATION_ANSWERS.contains(keyPopulation)) {
			return true;
		}
		String hivStatus = lettersOnly(screening.getHivStatus());
		return HIV_POSITIVE_ANSWERS.contains(hivStatus);
	}

	/** Pregnant when the key population answer includes "PREGNANCY" (e.g. ["PREGNANCY","DIABETES"]). */
	static boolean pregnant(ScreeningRecord screening) {
		String keyPopulation = screening.getKeyPopulationRiskFactors();
		return keyPopulation != null && keyPopulation.toUpperCase(Locale.ROOT).contains("PREGNANCY");
	}

	/** X-ray state of one app row; null when the row says nothing about the X-ray. */
	public static XrayState appXray(AppTestRecord row) {
		boolean notReferred = Boolean.FALSE.equals(row.getXrayReferred());
		boolean notConducted = Boolean.FALSE.equals(row.getXrayConducted());
		if (notReferred || notConducted) {
			return XrayState.NOT_DONE;
		}

		Optional<XrayState> result = ResultValues.xray(row.getXrayResult());
		if (result.isPresent()) {
			return result.get();
		}

		// Referred or conducted, but no usable result yet.
		if (Boolean.TRUE.equals(row.getXrayConducted()) || Boolean.TRUE.equals(row.getXrayReferred())) {
			return XrayState.PENDING;
		}
		return null;
	}

	/** NAAT state of one app row; null when the row says nothing about the NAAT. */
	public static NaatState appNaat(AppTestRecord row) {
		if (Boolean.FALSE.equals(row.getNaatConducted())) {
			return NaatState.NOT_DONE;
		}

		Optional<NaatState> result = ResultValues.naat(row.getNaatResult());
		if (result.isPresent()) {
			return result.get();
		}

		// Conducted or sputum referred, but no usable result yet.
		if (Boolean.TRUE.equals(row.getNaatConducted()) || Boolean.TRUE.equals(row.getSputumReferred())) {
			return NaatState.PENDING;
		}
		if (Boolean.FALSE.equals(row.getSputumReferred())) {
			return NaatState.NOT_DONE;
		}
		return null;
	}

	/** The X-ray state of the latest app row that says anything about the X-ray. */
	private static Reading<XrayState> latestAppXray(List<AppTestRecord> rowsLatestFirst) {
		for (AppTestRecord row : rowsLatestFirst) {
			XrayState state = appXray(row);
			if (state != null) {
				return new Reading<>(state, row.getRecordedAt(), row.getVanID(), false, isResult(state));
			}
		}
		return null;
	}

	/** The X-ray state of the latest app row that says anything about the X-ray other than PENDING. */
	private static Reading<XrayState> latestFinishedAppXray(List<AppTestRecord> rowsLatestFirst) {
		for (AppTestRecord row : rowsLatestFirst) {
			XrayState state = appXray(row);
			if (state != null && state != XrayState.PENDING) {
				return new Reading<>(state, row.getRecordedAt(), row.getVanID(), false, isResult(state));
			}
		}
		return null;
	}

	/** The NAAT state of the latest app row that says anything about the NAAT. */
	private static Reading<NaatState> latestAppNaat(List<AppTestRecord> rowsLatestFirst) {
		for (AppTestRecord row : rowsLatestFirst) {
			NaatState state = appNaat(row);
			if (state != null) {
				return new Reading<>(state, row.getRecordedAt(), row.getVanID(), false, isResult(state));
			}
		}
		return null;
	}

	/** The newest reading of all X-ray device orders. */
	private static Reading<XrayState> latestDeviceXray(List<DeviceTestRecord> orders) {
		Reading<XrayState> newest = null;
		for (DeviceTestRecord order : orders) {
			if (!XRAY_ORDER_TYPE.equals(order.getOrderType())) {
				continue;
			}
			XrayState result = order.isHasResult() ? ResultValues.xray(order.getResultSummary()).orElse(null) : null;
			newest = newer(newest, deviceReading(order, result, XrayState.PENDING));
		}
		return newest;
	}

	/** The newest reading of the X-ray device orders that have a result (INVALID included, PENDING left out). */
	private static Reading<XrayState> latestFinishedDeviceXray(List<DeviceTestRecord> orders) {
		Reading<XrayState> newest = null;
		for (DeviceTestRecord order : orders) {
			if (!XRAY_ORDER_TYPE.equals(order.getOrderType()) || !order.isHasResult()) {
				continue;
			}
			XrayState result = ResultValues.xray(order.getResultSummary()).orElse(null);
			if (result != null) {
				newest = newer(newest, new Reading<>(result, resultTime(order), order.getVanID(), true,
						isResult(result)));
			}
		}
		return newest;
	}

	/** The newest reading of all NAAT device orders (MTB, MTB_PLUS). */
	private static Reading<NaatState> latestDeviceNaat(List<DeviceTestRecord> orders) {
		Reading<NaatState> newest = null;
		for (DeviceTestRecord order : orders) {
			if (!NAAT_ORDER_TYPES.contains(order.getOrderType())) {
				continue;
			}
			NaatState result = order.isHasResult() ? ResultValues.naat(order.getResultSummary()).orElse(null) : null;
			newest = newer(newest, deviceReading(order, result, NaatState.PENDING));
		}
		return newest;
	}

	/**
	 * What one device order says:
	 * <ul>
	 * <li>it has a usable result → that result (INVALID too, when the AI could not read the X-ray);</li>
	 * <li>it has a result row without a usable value (e.g. "CAD Pending") → PENDING;</li>
	 * <li>it has no result yet but the order is still open → PENDING;</li>
	 * <li>it was closed or failed without a result → nothing (null).</li>
	 * </ul>
	 *
	 * @param result  the order's usable result, or null
	 * @param pending the PENDING value of this test
	 */
	private static <S> Reading<S> deviceReading(DeviceTestRecord order, S result, S pending) {
		if (result != null) {
			return new Reading<>(result, resultTime(order), order.getVanID(), true, isResult(result));
		}
		if (order.isHasResult()) {
			return new Reading<>(pending, resultTime(order), order.getVanID(), true, false);
		}
		if (isOpen(order)) {
			return new Reading<>(pending, order.getOrderedAt(), order.getVanID(), true, false);
		}
		return null;
	}

	/**
	 * The newer of two readings of the same test. When both have the same time, a real result wins over
	 * PENDING, and then the device wins over the app.
	 */
	static <S> Reading<S> newer(Reading<S> a, Reading<S> b) {
		if (a == null) {
			return b;
		}
		if (b == null) {
			return a;
		}
		if (isAfter(a.getAt(), b.getAt())) {
			return a;
		}
		if (isAfter(b.getAt(), a.getAt())) {
			return b;
		}
		// Same time.
		if (a.isResult() && !b.isResult()) {
			return a;
		}
		if (b.isResult() && !a.isResult()) {
			return b;
		}
		if (a.isFromDevice() && !b.isFromDevice()) {
			return a;
		}
		return b;
	}

	/** The newest of the given readings (any may be null); null when all are null. */
	private static Reading<?> newestOf(Reading<?>... readings) {
		Reading<?> newest = null;
		for (Reading<?> reading : readings) {
			if (reading == null) {
				continue;
			}
			if (newest == null || isAfter(reading.getAt(), newest.getAt())) {
				newest = reading;
			}
		}
		return newest;
	}

	/** The screening as a reading, only so it can take part in "newest record" (its state is not used). */
	private static Reading<Object> screeningReading(ScreeningRecord screening) {
		if (screening == null) {
			return null;
		}
		return new Reading<>(null, screening.getRecordedAt(), screening.getVanID(), false, false);
	}

	/** Service line of the latest screening, else of the latest app test row. */
	private static Integer serviceLine(ScreeningRecord latestScreening, AppTestRecord latestAppTest) {
		if (latestScreening != null && latestScreening.getProviderServiceMapID() != null) {
			return latestScreening.getProviderServiceMapID();
		}
		return latestAppTest == null ? null : latestAppTest.getProviderServiceMapID();
	}

	/** True when {@code first} is later than {@code second}; a missing time counts as the earliest. */
	private static boolean isAfter(LocalDateTime first, LocalDateTime second) {
		if (first == null) {
			return false;
		}
		return second == null || first.isAfter(second);
	}

	/** When the device result came; the order time if the result has no time. */
	private static LocalDateTime resultTime(DeviceTestRecord order) {
		return order.getResultAt() != null ? order.getResultAt() : order.getOrderedAt();
	}

	/** The order is still waiting for a result (PENDING, IN_PROGRESS or MANUAL_ENTRY). */
	private static boolean isOpen(DeviceTestRecord order) {
		if (order.getStatus() == null) {
			return false;
		}
		return OPEN_ORDER_STATUSES.contains(order.getStatus().toUpperCase(Locale.ROOT));
	}

	/**
	 * A real result: not PENDING, not NOT_DONE and not an X-ray the AI could not read (null is not a result
	 * either). INVALID does not close a retest request; a new X-ray is still needed.
	 */
	private static boolean isResult(Object state) {
		if (state == null) {
			return false;
		}
		return state != XrayState.PENDING && state != XrayState.NOT_DONE && state != XrayState.INVALID
				&& state != NaatState.PENDING && state != NaatState.NOT_DONE;
	}

	/** Lower case, letters and digits only: "None of the above" becomes "noneoftheabove". */
	private static String lettersOnly(String value) {
		return trim(value).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}

	private static String trim(String value) {
		return value == null ? "" : value.trim();
	}
}
