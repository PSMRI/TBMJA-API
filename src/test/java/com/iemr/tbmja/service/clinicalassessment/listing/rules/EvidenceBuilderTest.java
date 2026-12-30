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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.dto.clinicalassessment.listing.AppTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.BeneficiaryEvidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.DeviceTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.ScreeningRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestOrder;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestResult;

class EvidenceBuilderTest {

	private static final LocalDateTime DAY1 = LocalDateTime.of(2026, 11, 1, 10, 0);
	private static final LocalDateTime DAY2 = DAY1.plusDays(1);
	private static final LocalDateTime DAY3 = DAY1.plusDays(2);

	private static ScreeningRecord screening(long id, int van, LocalDateTime at, boolean symptom, boolean risk) {
		return new ScreeningRecord(id, 1L, van, 7, at, null, symptom, risk, null, null);
	}

	@Test
	void pregnantWhenTheKeyPopulationAnswerIncludesPregnancy() {
		assertTrue(EvidenceBuilder.pregnant(screening(null, "[\"PREGNANCY\",\"DIABETES\"]", null)));
		assertFalse(EvidenceBuilder.pregnant(screening(null, "[\"DIABETES\"]", null)));
		assertFalse(EvidenceBuilder.pregnant(screening(null, null, null)));
	}

	private static ScreeningRecord screening(String symptomaticAnswer, String keyPopulation, String hiv) {
		return new ScreeningRecord(1L, 1L, 409, 7, DAY1, symptomaticAnswer, false, false, keyPopulation, hiv);
	}

	private static AppTestRecord app(long id, int van, LocalDateTime at, Boolean xrayReferred, Boolean xrayConducted,
			String xray, Boolean sputumReferred, Boolean naatConducted, String naat) {
		return new AppTestRecord(id, 1L, van, 7, at, xrayReferred, xrayConducted, xray, sputumReferred, naatConducted, naat);
	}

	private static DeviceTestRecord device(String type, String status, int van, LocalDateTime orderedAt, String result,
			LocalDateTime resultAt) {
		return new DeviceTestRecord(100L, "ORD-" + orderedAt, type, status, van, orderedAt, result != null, result, resultAt, "EMRLITE", false);
	}

	@Test
	void appRowGivesXrayAndNaat() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(screening(5, 409, DAY1, false, false)),
				List.of(app(9, 409, DAY1, true, true, "TB Presumptive", true, true, "MTB not detected")), List.of(),
				null);
		assertEquals(XrayState.ABNORMAL, e.getEvidence().getXray());
		assertEquals(NaatState.NEGATIVE, e.getEvidence().getNaat());
		assertEquals(409, e.getEvidence().getVanID());
		assertEquals(5L, e.getLatestScreeningID());
		assertEquals(9L, e.getLatestDiagnosticsID());
		assertEquals(7, e.getProviderServiceMapID());
		assertEquals(DAY1, e.getUpdatedAt());
	}

	@Test
	void scenario16_newestVisitRowIsUsed() {
		List<AppTestRecord> rows = List.of(
				app(2, 409, DAY2, true, true, "Normal", null, null, null),
				app(1, 409, DAY1, true, true, "TB Presumptive", null, null, null));
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), rows, List.of(), null);
		assertEquals(XrayState.NORMAL, e.getEvidence().getXray());
		assertEquals(2L, e.getLatestDiagnosticsID());
	}

	@Test
	void olderRowIsUsedWhenTheNewestSaysNothingAboutTheTest() {
		List<AppTestRecord> rows = List.of(
				app(2, 409, DAY2, null, null, null, null, null, null),
				app(1, 409, DAY1, true, true, "Abnormal", null, null, null));
		assertEquals(XrayState.ABNORMAL, EvidenceBuilder.build(List.of(), rows, List.of(), null).getEvidence().getXray());
	}

	@Test
	void scenario17_newerDeviceXrayBeatsAppXray() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(screening(5, 409, DAY1, false, false)),
				List.of(app(1, 409, DAY1, true, true, "Normal", false, null, null)),
				List.of(device("XRAY_CHEST", "COMPLETED", 410, DAY2, "TB Presumptive", DAY2)), null);
		assertEquals(XrayState.ABNORMAL, e.getEvidence().getXray());
		assertEquals(410, e.getEvidence().getVanID(), "camp of the newest record");
		assertEquals(DAY2, e.getUpdatedAt());
		assertEquals(ListingReason.ABNORMAL_CXR,
				ListingRules.decide(e.getEvidence(), LocalDate.of(2026, 11, 5)).getReasons().iterator().next());
	}

	@Test
	void newerAppResultBeatsOlderDeviceResult() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(),
				List.of(app(1, 409, DAY3, true, true, "Normal", null, null, null)),
				List.of(device("XRAY_CHEST", "COMPLETED", 409, DAY1, "TB Presumptive", DAY2)), null);
		assertEquals(XrayState.NORMAL, e.getEvidence().getXray());
	}

	@Test
	void openDeviceOrderNewerThanResultIsPending() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(),
				List.of(app(1, 409, DAY1, null, null, null, true, true, "MTB not detected")),
				List.of(device("MTB", "PENDING", 409, DAY2, null, null)), null);
		assertEquals(NaatState.PENDING, e.getEvidence().getNaat());
	}

	@Test
	void closedDeviceOrderWithoutResultIsIgnored() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(),
				List.of(app(1, 409, DAY1, null, null, null, true, true, "MTB not detected")),
				List.of(device("MTB_PLUS", "CLOSED", 409, DAY2, null, null)), null);
		assertEquals(NaatState.NEGATIVE, e.getEvidence().getNaat());
	}

	@Test
	void deviceNaatPositiveFromMtbPlus() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), List.of(),
				List.of(device("MTB_PLUS", "COMPLETED", 409, DAY1, "TB Positive", DAY2)), null);
		assertEquals(NaatState.POSITIVE, e.getEvidence().getNaat());
	}

	@Test
	void deviceResultWithoutValueIsPending() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), List.of(),
				List.of(device("XRAY_CHEST", "COMPLETED", 409, DAY1, "CAD Pending", DAY2)), null);
		assertEquals(XrayState.PENDING, e.getEvidence().getXray());
	}

	@Test
	void sameTimeResultBeatsPending() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(),
				List.of(app(1, 409, DAY1, true, true, "Abnormal", null, null, null)),
				List.of(device("XRAY_CHEST", "PENDING", 409, DAY1, null, null)), null);
		assertEquals(XrayState.ABNORMAL, e.getEvidence().getXray());
	}

	@Test
	void appXrayStates() {
		assertEquals(XrayState.NOT_DONE, EvidenceBuilder.appXray(app(1, 1, DAY1, false, null, null, null, null, null)));
		assertEquals(XrayState.NOT_DONE, EvidenceBuilder.appXray(app(1, 1, DAY1, true, false, null, null, null, null)));
		assertEquals(XrayState.PENDING, EvidenceBuilder.appXray(app(1, 1, DAY1, true, true, null, null, null, null)));
		assertEquals(XrayState.PENDING, EvidenceBuilder.appXray(app(1, 1, DAY1, true, null, null, null, null, null)));
		assertEquals(XrayState.PENDING,
				EvidenceBuilder.appXray(app(1, 1, DAY1, true, true, "CAD Pending", null, null, null)));
		assertNull(EvidenceBuilder.appXray(app(1, 1, DAY1, null, null, null, null, null, null)));
	}

	@Test
	void appNaatStates() {
		assertEquals(NaatState.NOT_DONE, EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, true, false, null)));
		assertEquals(NaatState.NOT_DONE, EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, false, null, null)));
		assertEquals(NaatState.PENDING, EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, true, null, null)));
		assertEquals(NaatState.PENDING,
				EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, true, true, "Indeterminate")));
		assertEquals(NaatState.POSITIVE,
				EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, true, true, "MTB detected")));
		assertNull(EvidenceBuilder.appNaat(app(1, 1, DAY1, null, null, null, null, null, null)));
	}

	@Test
	void symptomsAndRiskFromLatestScreening() {
		BeneficiaryEvidence e = EvidenceBuilder.build(
				List.of(screening(2, 409, DAY2, true, false), screening(1, 409, DAY1, false, true)), List.of(),
				List.of(), null);
		assertTrue(e.getEvidence().isSymptomatic());
		assertFalse(e.getEvidence().isRiskFactor());
		assertEquals(2L, e.getLatestScreeningID());
	}

	@Test
	void symptomaticAnswerKeyPopulationAndHiv() {
		assertTrue(EvidenceBuilder.symptomatic(screening("Yes", null, null)));
		assertFalse(EvidenceBuilder.symptomatic(screening("No", null, null)));
		assertTrue(EvidenceBuilder.riskFactor(screening(null, "MIGRANT", null)));
		assertFalse(EvidenceBuilder.riskFactor(screening(null, "None of the above", null)));
		assertFalse(EvidenceBuilder.riskFactor(screening(null, " ", null)));
		assertTrue(EvidenceBuilder.riskFactor(screening(null, null, "Reactive")));
		assertTrue(EvidenceBuilder.riskFactor(screening(null, null, "Positive")));
		assertFalse(EvidenceBuilder.riskFactor(screening(null, null, "Non-Reactive")));
		assertFalse(EvidenceBuilder.riskFactor(screening(null, null, "Unknown")));
	}

	@Test
	void noRecordsAtAll() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), List.of(), List.of(), LocalDate.of(2020, 1, 1));
		assertEquals(XrayState.NOT_DONE, e.getEvidence().getXray());
		assertNull(e.getEvidence().getVanID());
		assertNull(e.getUpdatedAt());
		assertNull(e.getLatestScreeningID());
	}

	@Test
	void screeningOnlyChildGetsCampFromScreening() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(screening(5, 411, DAY1, false, false)), List.of(),
				List.of(), LocalDate.of(2018, 1, 1));
		assertEquals(411, e.getEvidence().getVanID());
		assertTrue(ListingRules.decide(e.getEvidence(), LocalDate.of(2026, 11, 5)).listed());
	}

	@Test
	void newOrderAfterAnAiInvalidXrayIsPending() {
		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), List.of(),
				List.of(device("XRAY_CHEST", "CLOSED", 409, DAY1, "AI Invalid Result", DAY2),
						device("XRAY_CHEST", "PENDING", 409, DAY3, null, null)), null);
		assertEquals(XrayState.PENDING, e.getEvidence().getXray(), "the AI-invalid X-ray is no longer kept");
	}

	@Test
	void aiInvalidXrayStillReadsAsInvalid() {
		List<DeviceTestRecord> devices = List.of(device("XRAY_CHEST", "CLOSED", 409, DAY1, "AI Invalid Result", DAY2));
		assertEquals(XrayState.INVALID, EvidenceBuilder.build(List.of(), List.of(), devices, null).getEvidence().getXray());
	}

	@Test
	void govtTestWaitingForItsResultWithADocumentIsFlagged() {
		assertTrue(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "GOVERNMENT", "MANUAL_ENTRY", null, true))));
		assertTrue(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("MTB", null, "MANUAL_ENTRY", null, true))),
				"no provider counts as government");
		assertTrue(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("MTB_PLUS", " ", "manual_entry", "  ", true))),
				"empty provider and empty result summary");

		BeneficiaryEvidence e = EvidenceBuilder.build(List.of(), List.of(),
				List.of(govt("XRAY_CHEST", "GOVERNMENT", "MANUAL_ENTRY", null, true)), null);
		assertTrue(e.getEvidence().isGovtTestAwaitingResult());
		assertEquals(XrayState.PENDING, e.getEvidence().getXray(), "the X-ray state itself does not change");
	}

	@Test
	void govtTestIsNotFlaggedWithAResultWithoutADocumentFromAVendorOrInAnotherStatus() {
		assertFalse(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "GOVERNMENT", "MANUAL_ENTRY", "Normal", true))));
		assertFalse(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "GOVERNMENT", "MANUAL_ENTRY", null, false))));
		assertFalse(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "EMRLITE", "MANUAL_ENTRY", null, true))));
		assertFalse(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "GOVERNMENT", "CLOSED", null, true))));
		assertFalse(EvidenceBuilder.hasGovtTestAwaitingResult(List.of(govt("XRAY_CHEST", "GOVERNMENT", "PENDING", null, true))));
		assertFalse(EvidenceBuilder.build(List.of(), List.of(), List.of(), null).getEvidence().isGovtTestAwaitingResult());
	}

	private static DeviceTestRecord govt(String type, String provider, String status, String result, boolean document) {
		return new DeviceTestRecord(100L, "ORD-1", type, status, 409, DAY1, result != null, result,
				result == null ? null : DAY2, provider, document);
	}

	@Test
	void laterRealXrayReplacesTheAiInvalidOne() {
		List<DeviceTestRecord> devices = List.of(
				device("XRAY_CHEST", "CLOSED", 409, DAY1, "AI Invalid Result", DAY1),
				device("XRAY_CHEST", "COMPLETED", 409, DAY2, "Normal", DAY2));
		assertEquals(XrayState.NORMAL, EvidenceBuilder.build(List.of(), List.of(), devices, null).getEvidence().getXray());
	}

	@Test
	void pendingAfterARealXrayAfterTheAiInvalidOneIsPending() {
		List<DeviceTestRecord> devices = List.of(
				device("XRAY_CHEST", "PENDING", 409, DAY3, null, null),
				device("XRAY_CHEST", "CLOSED", 409, DAY1, "AI Invalid Result", DAY1),
				device("XRAY_CHEST", "COMPLETED", 409, DAY2, "Normal", DAY2));
		assertEquals(XrayState.PENDING, EvidenceBuilder.build(List.of(), List.of(), devices, null).getEvidence().getXray());
	}

	@Test
	void aiInvalidXrayIsNotAResultForRetests() {
		List<DeviceTestRecord> devices = List.of(device("XRAY_CHEST", "CLOSED", 409, DAY1, "AI Invalid Result", DAY2));
		assertEquals(List.of(), EvidenceBuilder.results(List.of(), devices));
		assertEquals(List.of(new TestOrder(RetestTestType.XRAY, "ORD-" + DAY1, DAY1)), EvidenceBuilder.orders(devices),
				"the order still counts as placed");
	}

	@Test
	void realResultsOnlyOldestFirst() {
		List<AppTestRecord> rows = List.of(
				app(2, 409, DAY3, true, true, "Normal", true, true, "Indeterminate"),
				app(1, 409, DAY1, true, null, null, true, true, "MTB not detected"));
		List<DeviceTestRecord> devices = List.of(
				device("MTB_PLUS", "COMPLETED", 409, DAY1, "TB Negative", DAY2),
				device("XRAY_CHEST", "COMPLETED", 409, DAY2, "CAD Pending", DAY2),
				device("MTB", "PENDING", 409, DAY3, null, null));

		List<TestResult> results = EvidenceBuilder.results(rows, devices);

		assertEquals(List.of(new TestResult(RetestTestType.NAAT, DAY1, null),
				new TestResult(RetestTestType.NAAT, DAY2, "ORD-" + DAY1),
				new TestResult(RetestTestType.XRAY, DAY3, null)), results);
		assertEquals(results, EvidenceBuilder.build(List.of(), rows, devices, null).getResults());
	}

	@Test
	void rowSilentAboutXrayGivesNoXrayResult() {
		List<AppTestRecord> rows = List.of(app(1, 409, DAY1, null, null, null, true, true, "MTB not detected"));

		assertEquals(List.of(new TestResult(RetestTestType.NAAT, DAY1, null)), EvidenceBuilder.results(rows, List.of()));
	}

	@Test
	void ordersSkipClosedOrdersWithoutAResult() {
		DeviceTestRecord waiting = device("MTB", "PENDING", 409, DAY2, null, null);
		DeviceTestRecord closed = device("XRAY_CHEST", "CLOSED", 409, DAY1, null, null);
		DeviceTestRecord withResult = device("XRAY_CHEST", "COMPLETED", 409, DAY1, "Normal", DAY2);

		List<TestOrder> orders = EvidenceBuilder.orders(List.of(waiting, closed, withResult));

		assertEquals(List.of(new TestOrder(RetestTestType.XRAY, "ORD-" + DAY1, DAY1),
				new TestOrder(RetestTestType.NAAT, "ORD-" + DAY2, DAY2)), orders, "oldest first, closed one left out");
	}
}
