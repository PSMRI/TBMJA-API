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
package com.iemr.tbmja.service.clinicalassessment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.LatestXrayOrder;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DiagnosticResultRepo;

class CxrResultServiceTest {

	private static final long AMRIT_ID = 947705813085L;

	private DiagnosticResultRepo repo;
	private CxrResultService service;
	private ClinicalAssessmentCase theCase;

	@BeforeEach
	void setUp() {
		repo = mock(DiagnosticResultRepo.class);
		service = new CxrResultService(repo);
		theCase = new ClinicalAssessmentCase();
		theCase.setCaseID(1L);
		theCase.setBeneficiaryID(AMRIT_ID);
	}

	private static AssessmentRequest form(String externalOrderID, AssessmentOutcome outcome) {
		return new AssessmentRequest(9050471001L, null, true, externalOrderID, "Cavity", null, outcome, null, null,
				null, null, null, null, null, null, null, null, null);
	}

	private static LatestXrayOrder order(String status, Integer vanID, Long resultID) {
		return new LatestXrayOrder(5L, "XRAY-ORDER-1", status, vanID, 12, resultID);
	}

	private void latest(LatestXrayOrder order) {
		when(repo.findLatestXrayOrder(AMRIT_ID)).thenReturn(Optional.ofNullable(order));
	}

	private String rejected(AssessmentRequest r) {
		return assertThrows(BadRequestException.class, () -> service.checkOrder(theCase, r)).getMessage();
	}

	@Test
	void theLatestOpenXrayOrderWithACampIsAccepted() {
		LatestXrayOrder latest = order("MANUAL_ENTRY", 409, null);
		latest(latest);

		assertSame(latest, service.checkOrder(theCase, form(" XRAY-ORDER-1 ", AssessmentOutcome.SUGGESTIVE_OF_TB)));
	}

	@Test
	void theXrayOrderAndAnOldFormOutcomeAreRequired() {
		assertEquals(CxrResultService.XRAY_ORDER_REQUIRED, rejected(form(" ", AssessmentOutcome.NORMAL)));
		assertEquals(CxrResultService.XRAY_ORDER_REQUIRED, rejected(form(null, AssessmentOutcome.NORMAL)));
		assertEquals(CxrResultService.OUTCOME_NOT_ALLOWED, rejected(form("XRAY-ORDER-1", AssessmentOutcome.PULMONARY_TB)));
		assertEquals(CxrResultService.OUTCOME_NOT_ALLOWED, rejected(form("XRAY-ORDER-1", null)));
	}

	@Test
	void onlyTheLatestOpenXrayOrderWithACampCanBeAssessed() {
		latest(null);
		assertEquals(CxrResultService.NOT_THE_LATEST_XRAY, rejected(form("XRAY-ORDER-1", AssessmentOutcome.NORMAL)));

		latest(order("COMPLETED", 409, 10L));
		assertEquals(CxrResultService.NOT_THE_LATEST_XRAY, rejected(form("XRAY-ORDER-OLD", AssessmentOutcome.NORMAL)));

		latest(order("CLOSED", 409, 10L));
		assertEquals(CxrResultService.ORDER_CLOSED, rejected(form("XRAY-ORDER-1", AssessmentOutcome.NORMAL)));

		latest(order("MANUAL_ENTRY", null, null));
		assertEquals(CxrResultService.ORDER_HAS_NO_CAMP, rejected(form("XRAY-ORDER-1", AssessmentOutcome.NORMAL)));
		service.checkOrder(theCase, form("XRAY-ORDER-1", AssessmentOutcome.INCONCLUSIVE));
	}

	@Test
	void anExistingResultIsOverwrittenAndTheOrderCompleted() {
		service.writeResult(theCase, order("MANUAL_ENTRY", 409, 10L), AssessmentOutcome.SUGGESTIVE_OF_TB, "chetan03");

		verify(repo).overwriteXrayResult(10L, "TB Presumptive", true, "SUGGESTIVE_OF_TB", "chetan03");
		verify(repo).completeXrayOrder(5L, "chetan03");
		verify(repo, never()).insertXrayResult(any(), any(), any(), anyBoolean(), any(), any());
	}

	@Test
	void aMissingResultIsCreated() {
		LatestXrayOrder waiting = order("MANUAL_ENTRY", 409, null);

		service.writeResult(theCase, waiting, AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, "chetan03");

		verify(repo).insertXrayResult(waiting, AMRIT_ID, "Abnormal but not TB Presumptive", false,
				"NOT_SUGGESTIVE_OF_TB", "chetan03");
		verify(repo).completeXrayOrder(5L, "chetan03");
	}

	@Test
	void aCompletedOrderIsLeftAsItIs() {
		service.writeResult(theCase, order("COMPLETED", 409, 10L), AssessmentOutcome.NORMAL, "chetan03");

		verify(repo).overwriteXrayResult(10L, "Normal", false, "NORMAL", "chetan03");
		verify(repo, never()).completeXrayOrder(any(), any());
	}

	@Test
	void inconclusiveKeepsTheResultAndTheOrder() {
		service.writeResult(theCase, order("COMPLETED", 409, 10L), AssessmentOutcome.INCONCLUSIVE, "chetan03");
		verify(repo).saveClinicalAssessmentResult(10L, "INCONCLUSIVE", "chetan03");

		service.writeResult(theCase, order("MANUAL_ENTRY", 409, null), AssessmentOutcome.INCONCLUSIVE, "chetan03");
		verifyNoMoreInteractions(repo);
	}
}
