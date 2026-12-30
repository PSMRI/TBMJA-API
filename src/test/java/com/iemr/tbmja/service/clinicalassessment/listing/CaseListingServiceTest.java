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
package com.iemr.tbmja.service.clinicalassessment.listing;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.JOB_USER;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.ListingChange;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.listing.AppTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.BeneficiaryEvidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.DeviceTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.Evidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestOrder;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestResult;
import com.iemr.tbmja.dto.clinicalassessment.listing.IdentityRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingRunCounts;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;

class CaseListingServiceTest {

	private static final Long BEN = 11L;
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);
	private static final LocalDateTime RECORD_AT = NOW.minusDays(1);

	private CaseEvidenceRepo evidenceRepo;
	private ClinicalAssessmentCaseRepo caseRepo;
	private RetestRequestRepo retestRepo;
	private CaseListingService service;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		evidenceRepo = mock(CaseEvidenceRepo.class);
		caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		TransactionTemplate transaction = mock(TransactionTemplate.class);
		when(transaction.execute(any())).thenAnswer(i -> ((TransactionCallback<Object>) i.getArgument(0)).doInTransaction(null));
		retestRepo = mock(RetestRequestRepo.class);
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(List.of());
		service = new CaseListingService(evidenceRepo, caseRepo, transaction, retestRepo);
		when(caseRepo.findFirstByBenRegIDAndStatusInAndDeletedFalseOrderByCaseIDDesc(eq(BEN), any()))
				.thenReturn(Optional.empty());
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.empty());
		when(caseRepo.save(any())).thenAnswer(i -> i.getArgument(0));
	}

	private static BeneficiaryEvidence evidence(XrayState xray, NaatState naat) {
		return evidence(xray, naat, RECORD_AT);
	}

	private static BeneficiaryEvidence evidence(XrayState xray, NaatState naat, LocalDateTime at) {
		return new BeneficiaryEvidence(new Evidence(xray, naat, false, false, null, 409), 5L, 9L, 7, at, 900L, List.of(), List.of());
	}

	private static ClinicalAssessmentCase existing(CaseStatus status) {
		ClinicalAssessmentCase c = new ClinicalAssessmentCase();
		c.setCaseID(101L);
		c.setBenRegID(BEN);
		c.setVanID(409);
		c.setStatus(status);
		c.setReasonAbnormalCxr(true);
		c.setReasonNoCxrHighRisk(false);
		c.setReasonChild(false);
		c.setReasonAiInvalidCxr(false);
		c.setXrayState(XrayState.ABNORMAL);
		c.setNaatState(NaatState.NEGATIVE);
		c.setSymptomatic(false);
		c.setLatestScreeningID(5L);
		c.setLatestDiagnosticsID(9L);
		c.setEvidenceUpdatedAt(RECORD_AT);
		return c;
	}

	private void open(ClinicalAssessmentCase c) {
		when(caseRepo.findFirstByBenRegIDAndStatusInAndDeletedFalseOrderByCaseIDDesc(eq(BEN), any()))
				.thenReturn(Optional.of(c));
	}

	@Test
	void listedWithoutCaseCreatesPendingInitial() {
		assertEquals(ListingChange.LISTED, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));

		ArgumentCaptor<ClinicalAssessmentCase> saved = ArgumentCaptor.forClass(ClinicalAssessmentCase.class);
		verify(caseRepo).save(saved.capture());
		ClinicalAssessmentCase c = saved.getValue();
		assertEquals(CaseStatus.PENDING_INITIAL, c.getStatus());
		assertEquals(409, c.getVanID());
		assertEquals(7, c.getProviderServiceMapID());
		assertEquals(900L, c.getBeneficiaryID());
		assertTrue(c.getReasonAbnormalCxr());
		assertFalse(c.getReasonChild());
		assertEquals(NOW, c.getDateListed());
		assertEquals(RECORD_AT, c.getEvidenceUpdatedAt());
		assertEquals(JOB_USER, c.getCreatedBy());
	}

	@Test
	void govtTestAwaitingResultCreatesACaseWithReasonD() {
		BeneficiaryEvidence govt = evidence(XrayState.PENDING, NaatState.NOT_DONE);
		govt.getEvidence().setGovtTestAwaitingResult(true);

		assertEquals(ListingChange.LISTED, service.apply(BEN, govt, NOW));

		ArgumentCaptor<ClinicalAssessmentCase> saved = ArgumentCaptor.forClass(ClinicalAssessmentCase.class);
		verify(caseRepo).save(saved.capture());
		assertTrue(saved.getValue().getReasonAiInvalidCxr(), "reason D is kept in the old column");
		assertFalse(saved.getValue().getReasonAbnormalCxr());
		assertEquals(XrayState.PENDING, saved.getValue().getXrayState());
	}

	@Test
	void untouchedReasonDCaseIsWithdrawnWhenItsXrayGetsANormalResult() {
		ClinicalAssessmentCase c = existing(CaseStatus.PENDING_INITIAL);
		c.setReasonAbnormalCxr(false);
		c.setReasonAiInvalidCxr(true);
		c.setXrayState(XrayState.PENDING);
		open(c);
		when(caseRepo.withdrawUntouched(101L, "NOT_ELIGIBLE", JOB_USER)).thenReturn(1);

		assertEquals(ListingChange.WITHDRAWN,
				service.apply(BEN, evidence(XrayState.NORMAL, NaatState.NOT_DONE, NOW.minusHours(1)), NOW));
		verify(caseRepo).updateEvidence(eq(101L), eq(false), eq(false), eq(false), eq(true), eq(XrayState.NORMAL),
				eq(NaatState.NOT_DONE), anyBoolean(), any(), anyLong(), anyLong(), any(), anyString());
	}

	@Test
	void reasonDCaseMovesToReasonAWhenItsXrayIsAbnormal() {
		ClinicalAssessmentCase c = existing(CaseStatus.PENDING_INITIAL);
		c.setReasonAbnormalCxr(false);
		c.setReasonAiInvalidCxr(true);
		c.setXrayState(XrayState.PENDING);
		open(c);

		assertEquals(ListingChange.UPDATED,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NOT_DONE, NOW.minusHours(1)), NOW));
		verify(caseRepo).updateEvidence(eq(101L), eq(true), eq(false), eq(false), eq(false), eq(XrayState.ABNORMAL),
				eq(NaatState.NOT_DONE), anyBoolean(), any(), anyLong(), anyLong(), any(), anyString());
	}

	@Test
	void notListedWithoutCaseDoesNothing() {
		assertEquals(ListingChange.NONE, service.apply(BEN, evidence(XrayState.NORMAL, NaatState.NEGATIVE), NOW));
		verify(caseRepo, never()).save(any());
	}

	@Test
	void completedCaseIsNotReopenedBySameEvidence() {
		ClinicalAssessmentCase done = existing(CaseStatus.COMPLETED);
		done.setCompletedDate(NOW.minusHours(1));
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.of(done));

		assertEquals(ListingChange.NONE, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
		verify(caseRepo, never()).save(any());
	}

	@Test
	void newRecordsAfterCompletionOpenANewCase() {
		ClinicalAssessmentCase done = existing(CaseStatus.COMPLETED);
		done.setCompletedDate(NOW.minusDays(3));
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.of(done));

		assertEquals(ListingChange.LISTED, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
	}

	@Test
	void referredCaseIsNotReopenedByEvidenceFromBeforeTheReferral() {
		ClinicalAssessmentCase referred = existing(CaseStatus.REFER_HC);
		// the last nightly run saw older evidence; the new record came before the doctor referred the case
		referred.setEvidenceUpdatedAt(RECORD_AT.minusDays(2));
		referred.setCompletedDate(NOW.minusHours(1));
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.of(referred));

		assertEquals(ListingChange.NONE, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
		verify(caseRepo, never()).save(any());
	}

	@Test
	void newRecordsAfterAReferralOpenANewCase() {
		ClinicalAssessmentCase referred = existing(CaseStatus.REFER_HC);
		referred.setCompletedDate(NOW.minusDays(3));
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.of(referred));

		assertEquals(ListingChange.LISTED, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
	}

	@Test
	void withdrawnCaseReopensOnlyOnNewerRecords() {
		ClinicalAssessmentCase withdrawn = existing(CaseStatus.WITHDRAWN);
		when(caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(BEN)).thenReturn(Optional.of(withdrawn));

		assertEquals(ListingChange.NONE, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
		assertEquals(ListingChange.LISTED,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE, RECORD_AT.plusHours(2)), NOW));
	}

	@Test
	void openCaseWithSameEvidenceIsNotWritten() {
		open(existing(CaseStatus.PENDING_INITIAL));
		assertEquals(ListingChange.NONE, service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW));
		verify(caseRepo, never()).updateEvidence(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
				any(), any());
	}

	@Test
	void openCaseGetsNewEvidence() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));
		BeneficiaryEvidence newer = new BeneficiaryEvidence(
				new Evidence(XrayState.ABNORMAL, NaatState.NOT_DONE, true, false, LocalDate.of(2015, 1, 1), 409), 6L,
				9L, 7, NOW.minusHours(1), 900L, List.of(), List.of());

		assertEquals(ListingChange.UPDATED, service.apply(BEN, newer, NOW));
		verify(caseRepo).updateEvidence(101L, true, false, true, false, XrayState.ABNORMAL, NaatState.NOT_DONE, true, false, 6L, 9L,
				NOW.minusHours(1), JOB_USER);
		verify(caseRepo, never()).save(any());
	}

	@Test
	void scenario37_untouchedPendingInitialIsWithdrawnWhenNaatPositive() {
		open(existing(CaseStatus.PENDING_INITIAL));
		when(caseRepo.withdrawUntouched(101L, "NAAT_POSITIVE", JOB_USER)).thenReturn(1);

		assertEquals(ListingChange.WITHDRAWN,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.POSITIVE, NOW.minusHours(1)), NOW));
		verify(caseRepo).updateEvidence(eq(101L), eq(true), eq(false), eq(false), eq(false), eq(XrayState.ABNORMAL),
				eq(NaatState.POSITIVE), anyBoolean(), any(), anyLong(), anyLong(), any(), anyString());
	}

	@Test
	void scenario38_caseWithDraftStays() {
		open(existing(CaseStatus.PENDING_INITIAL));
		when(caseRepo.withdrawUntouched(any(), any(), any())).thenReturn(0);

		assertEquals(ListingChange.UPDATED,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.POSITIVE, NOW.minusHours(1)), NOW));
	}

	@Test
	void scenario38a_inReviewCaseIsNeverWithdrawn() {
		open(existing(CaseStatus.IN_REVIEW));
		assertEquals(ListingChange.UPDATED,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.POSITIVE, NOW.minusHours(1)), NOW));
		verify(caseRepo, never()).withdrawUntouched(any(), any(), any());
	}

	@Test
	void reReviewCaseIsNeverWithdrawn() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));
		service.apply(BEN, evidence(XrayState.NORMAL, NaatState.NEGATIVE, NOW.minusHours(1)), NOW);
		verify(caseRepo, never()).withdrawUntouched(any(), any(), any());
	}

	@Test
	void pendingResultKeepsTheCaseWaiting() {
		open(existing(CaseStatus.PENDING_INITIAL));
		assertEquals(ListingChange.UPDATED,
				service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.PENDING, NOW.minusHours(1)), NOW));
		verify(caseRepo, never()).withdrawUntouched(any(), any(), any());
		verify(caseRepo).updateEvidence(eq(101L), eq(true), eq(false), eq(false), eq(false), eq(XrayState.ABNORMAL),
				eq(NaatState.PENDING), anyBoolean(), any(), anyLong(), anyLong(), any(), anyString());
	}

	@Test
	void processLoadsTheBatchAndJoinsDeviceTestsByAmritId() {
		when(evidenceRepo.findScreenings(List.of(BEN))).thenReturn(List.of());
		when(evidenceRepo.findAppTests(List.of(BEN))).thenReturn(List.of(new AppTestRecord(9L, BEN, 409, 7, RECORD_AT,
				true, true, "Normal", null, null, null)));
		when(evidenceRepo.findIdentities(List.of(BEN))).thenReturn(List.of(new IdentityRecord(BEN, 900L, null)));
		when(evidenceRepo.findDeviceTests(List.of(900L))).thenReturn(List.of(new DeviceTestRecord(900L, "O1", "XRAY_CHEST",
				"COMPLETED", 409, RECORD_AT, true, "TB Presumptive", RECORD_AT.plusHours(1), "EMRLITE", true)));

		ListingRunCounts counts = new ListingRunCounts();
		service.process(List.of(BEN), NOW, counts);

		assertEquals(1, counts.listed());
		assertNull(counts.errorSummary());
	}

	@Test
	void oneFailingBeneficiaryDoesNotStopTheBatch() {
		Long other = 12L;
		when(evidenceRepo.findScreenings(any())).thenReturn(List.of());
		when(evidenceRepo.findAppTests(any())).thenReturn(List.of(
				new AppTestRecord(1L, BEN, 409, 7, RECORD_AT, true, true, "Abnormal", null, null, null),
				new AppTestRecord(2L, other, 409, 7, RECORD_AT, true, true, "Abnormal", null, null, null)));
		when(evidenceRepo.findIdentities(any())).thenReturn(List.of());
		when(caseRepo.findFirstByBenRegIDAndStatusInAndDeletedFalseOrderByCaseIDDesc(eq(other), any()))
				.thenThrow(new IllegalStateException("boom"));

		ListingRunCounts counts = new ListingRunCounts();
		service.process(List.of(other, BEN), NOW, counts);

		assertEquals(1, counts.listed());
		assertEquals(1, counts.failed());
		assertTrue(counts.errorSummary().contains("boom"));
	}

	private static BeneficiaryEvidence withResults(TestResult... results) {
		return new BeneficiaryEvidence(new Evidence(XrayState.ABNORMAL, NaatState.NEGATIVE, false, false, null, 409), 5L,
				9L, 7, RECORD_AT, 900L, List.of(results), List.of());
	}

	private static BeneficiaryEvidence withOrders(List<TestOrder> orders, TestResult... results) {
		return new BeneficiaryEvidence(new Evidence(XrayState.ABNORMAL, NaatState.NEGATIVE, false, false, null, 409), 5L,
				9L, 7, RECORD_AT, 900L, List.of(results), orders);
	}

	private static RetestRequest request(RetestTestType test, LocalDateTime requestedAt, String orderID, String downSynced) {
		RetestRequest r = new RetestRequest();
		r.setRetestRequestID(77L);
		r.setTestType(test);
		r.setStatus(RetestStatus.REQUESTED);
		r.setRequestedAt(requestedAt);
		r.setOrderID(orderID);
		r.setDownSynced(downSynced);
		return r;
	}

	@Test
	void scenario32_retestDoneAndNewEvidenceFlagged() {
		ClinicalAssessmentCase c = existing(CaseStatus.PENDING_RE_REVIEW);
		open(c);
		RetestRequest xray = request(RetestTestType.XRAY, NOW.minusDays(3), null, "P");
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(eq(List.of(101L)), any())).thenReturn(List.of(xray));
		LocalDateTime newXrayAt = NOW.minusHours(2);
		when(caseRepo.markNewEvidence(101L, newXrayAt, JOB_USER)).thenReturn(1);

		ListingChange change = service.apply(BEN, withResults(new TestResult(RetestTestType.XRAY, NOW.minusDays(9), null),
				new TestResult(RetestTestType.XRAY, newXrayAt, null)), NOW);

		assertEquals(ListingChange.UPDATED, change);
		assertEquals(RetestStatus.DONE, xray.getStatus());
		assertEquals(newXrayAt, xray.getDoneAt(), "the first result after the request");
		assertEquals("U", xray.getDownSynced(), "camp gets the change");
		verify(retestRepo).save(xray);
		verify(caseRepo).markNewEvidence(101L, newXrayAt, JOB_USER);
	}

	@Test
	void oldResultDoesNotCloseTheRequest() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));
		RetestRequest naat = request(RetestTestType.NAAT, NOW.minusDays(1), null, "N");
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(List.of(naat));

		service.apply(BEN, withResults(new TestResult(RetestTestType.NAAT, NOW.minusDays(5), null),
				new TestResult(RetestTestType.XRAY, NOW.minusHours(1), null)), NOW);

		assertEquals(RetestStatus.REQUESTED, naat.getStatus(), "only an X-ray came after the NAAT request");
		verify(retestRepo, never()).save(any());
	}

	@Test
	void requestWithOrderIdMatchesItsOwnOrder() {
		RetestRequest naat = request(RetestTestType.NAAT, NOW.minusDays(2), "ORD-9", "N");
		TestResult otherOrder = new TestResult(RetestTestType.NAAT, NOW.minusDays(1), "ORD-8");
		TestResult ownOrder = new TestResult(RetestTestType.NAAT, NOW.minusHours(3), "ORD-9");

		assertEquals(ownOrder, CaseListingService.matchingResult(naat, List.of(otherOrder, ownOrder)).orElseThrow());
		assertEquals(otherOrder, CaseListingService.matchingResult(naat, List.of(otherOrder)).orElseThrow(),
				"falls back to the first newer result when its own order has no result yet");
	}

	@Test
	void noResultsMeansNoRetestOrFlagWork() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));

		service.apply(BEN, evidence(XrayState.ABNORMAL, NaatState.NEGATIVE), NOW);

		verify(retestRepo, never()).findByCaseIDInAndStatusInAndDeletedFalse(any(), any());
		verify(caseRepo, never()).markNewEvidence(any(), any(), any());
	}

	@Test
	void campOrderAfterTheRequestMakesItOrdered() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));
		RetestRequest naat = request(RetestTestType.NAAT, NOW.minusDays(2), null, "P");
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(List.of(naat));
		TestOrder oldOrder = new TestOrder(RetestTestType.NAAT, "ORD-1", NOW.minusDays(5));
		TestOrder xrayOrder = new TestOrder(RetestTestType.XRAY, "ORD-2", NOW.minusDays(1));
		TestOrder retestOrder = new TestOrder(RetestTestType.NAAT, "ORD-3", NOW.minusHours(5));

		service.apply(BEN, withOrders(List.of(oldOrder, xrayOrder, retestOrder)), NOW);

		assertEquals(RetestStatus.ORDERED, naat.getStatus());
		assertEquals("ORD-3", naat.getOrderID(), "the first NAAT order placed after the request");
		assertEquals(NOW.minusHours(5), naat.getOrderedAt());
		assertEquals("U", naat.getDownSynced(), "camp gets the change");
		verify(retestRepo).save(naat);
	}

	@Test
	void orderAndResultInOneRunMakeItDone() {
		open(existing(CaseStatus.PENDING_RE_REVIEW));
		RetestRequest xray = request(RetestTestType.XRAY, NOW.minusDays(2), null, "N");
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(List.of(xray));
		TestOrder order = new TestOrder(RetestTestType.XRAY, "ORD-5", NOW.minusDays(1));

		service.apply(BEN, withOrders(List.of(order), new TestResult(RetestTestType.XRAY, NOW.minusHours(2), "ORD-5")),
				NOW);

		assertEquals(RetestStatus.DONE, xray.getStatus());
		assertEquals("ORD-5", xray.getOrderID());
		assertEquals(NOW.minusHours(2), xray.getDoneAt());
		verify(retestRepo).save(xray);
	}

	@Test
	void orderBeforeTheRequestIsNotTheRetest() {
		RetestRequest xray = request(RetestTestType.XRAY, NOW.minusDays(2), null, "N");
		TestOrder earlier = new TestOrder(RetestTestType.XRAY, "ORD-4", NOW.minusDays(3));

		assertTrue(CaseListingService.matchingOrder(xray, List.of(earlier)).isEmpty());
	}
}
