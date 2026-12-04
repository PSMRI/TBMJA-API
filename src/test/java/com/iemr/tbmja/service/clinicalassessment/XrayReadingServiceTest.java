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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.XrayOrderRow;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DiagnosticResultWriteRepo;

class XrayReadingServiceTest {

	private static final Long VISIT = 9050471001L;
	private static final Long AMRIT_ID = 947705813085L;

	private DiagnosticResultWriteRepo repo;
	private XrayReadingService service;
	private ClinicalAssessmentCase theCase;

	@BeforeEach
	void setUp() {
		repo = mock(DiagnosticResultWriteRepo.class);
		service = new XrayReadingService(repo);
		theCase = new ClinicalAssessmentCase();
		theCase.setCaseID(7L);
		theCase.setBeneficiaryID(AMRIT_ID);
	}

	private static XrayOrderRow order(String type, Long beneficiaryID, Long visitCode, Long resultID) {
		return new XrayOrderRow(2121L, beneficiaryID, type, visitCode, resultID);
	}

	@Test
	void xrayOrderOfTheVisitWithAResultIsAccepted() {
		XrayOrderRow found = order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L);
		when(repo.findOrder("SEED-9050471-XRAY-1")).thenReturn(Optional.of(found));

		assertEquals(found, service.checkOrder(theCase, VISIT, " SEED-9050471-XRAY-1 "));
	}

	@Test
	void unknownOrderIs400() {
		when(repo.findOrder("NOPE")).thenReturn(Optional.empty());

		BadRequestException e = assertThrows(BadRequestException.class,
				() -> service.checkOrder(theCase, VISIT, "NOPE"));
		assertEquals(XrayReadingService.NOT_AN_XRAY_OF_VISIT, e.getMessage());
	}

	@Test
	void naatOrderIs400() {
		when(repo.findOrder("O")).thenReturn(Optional.of(order("MTB", AMRIT_ID, VISIT, 1L)));

		assertThrows(BadRequestException.class, () -> service.checkOrder(theCase, VISIT, "O"));
	}

	@Test
	void orderOfAnotherBeneficiaryIs400() {
		when(repo.findOrder("O")).thenReturn(Optional.of(order("XRAY_CHEST", 111L, VISIT, 1L)));

		assertThrows(BadRequestException.class, () -> service.checkOrder(theCase, VISIT, "O"));
	}

	@Test
	void orderOfAnotherVisitIs400() {
		when(repo.findOrder("O")).thenReturn(Optional.of(order("XRAY_CHEST", AMRIT_ID, 123L, 1L)));

		assertThrows(BadRequestException.class, () -> service.checkOrder(theCase, VISIT, "O"));
	}

	@Test
	void orderWithoutAResultIs400() {
		when(repo.findOrder("O")).thenReturn(Optional.of(order("XRAY_CHEST", AMRIT_ID, VISIT, null)));

		BadRequestException e = assertThrows(BadRequestException.class,
				() -> service.checkOrder(theCase, VISIT, "O"));
		assertEquals(XrayReadingService.NO_RESULT_YET, e.getMessage());
	}

	@Test
	void suggestiveOfTbUpdatesTheResultAndConfirmsTb() {
		when(repo.findLatestTbSuspectedID(AMRIT_ID)).thenReturn(Optional.of(451L));

		service.record(order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L), AssessmentOutcome.SUGGESTIVE_OF_TB, 7L, "chetan03");

		verify(repo).updateXrayResult(1386L, "TB Presumptive", true, "chetan03");
		verify(repo).updateTbSuspectedXray(451L, "TB Presumptive", true, "chetan03");
	}

	@Test
	void suggestiveOfTbWithoutTbSuspectedRowOnlyUpdatesTheResult() {
		when(repo.findLatestTbSuspectedID(AMRIT_ID)).thenReturn(Optional.empty());

		service.record(order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L), AssessmentOutcome.SUGGESTIVE_OF_TB, 7L, "chetan03");

		verify(repo).updateXrayResult(1386L, "TB Presumptive", true, "chetan03");
		verify(repo, never()).updateTbSuspectedXray(any(), any(), anyBoolean(), any());
	}

	@Test
	void normalUpdatesTheResultAndTbSuspectedWithoutConfirming() {
		when(repo.findLatestTbSuspectedID(AMRIT_ID)).thenReturn(Optional.of(451L));

		service.record(order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L), AssessmentOutcome.NORMAL, 7L, "chetan03");

		verify(repo).updateXrayResult(1386L, "Normal", false, "chetan03");
		verify(repo).updateTbSuspectedXray(451L, "Normal", false, "chetan03");
	}

	@Test
	void notSuggestiveOfTbUpdatesTheResultAndTbSuspectedWithoutConfirming() {
		when(repo.findLatestTbSuspectedID(AMRIT_ID)).thenReturn(Optional.of(451L));

		service.record(order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L), AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, 7L,
				"chetan03");

		verify(repo).updateXrayResult(1386L, "Abnormal but not TB Presumptive", false, "chetan03");
		verify(repo).updateTbSuspectedXray(451L, "Abnormal but not TB Presumptive", false, "chetan03");
	}

	@Test
	void inconclusiveChangesNothing() {
		service.record(order("XRAY_CHEST", AMRIT_ID, VISIT, 1386L), AssessmentOutcome.INCONCLUSIVE, 7L, "chetan03");

		verify(repo, never()).updateXrayResult(any(), any(), anyBoolean(), any());
		verify(repo, never()).updateTbSuspectedXray(any(), any(), anyBoolean(), any());
	}
}
