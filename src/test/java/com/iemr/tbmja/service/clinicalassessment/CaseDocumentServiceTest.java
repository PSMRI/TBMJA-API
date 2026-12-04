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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDownloadResponse;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.BeneficiaryDetailsRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.StoredDocument;

class CaseDocumentServiceTest {

	private static final int DOCTOR = 2541;
	private static final long AMRIT_ID = 827963652052L;

	private DoctorAccessService access;
	private ClinicalAssessmentCaseRepo caseRepo;
	private BeneficiaryDetailsRepo repo;
	private DocumentLinkSigner signer;
	private CaseDocumentService service;

	@BeforeEach
	void setUp() {
		access = mock(DoctorAccessService.class);
		caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		repo = mock(BeneficiaryDetailsRepo.class);
		signer = mock(DocumentLinkSigner.class);
		service = new CaseDocumentService(new CaseAccessService(access, caseRepo), repo, signer);
		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409));
		ClinicalAssessmentCase c = new ClinicalAssessmentCase();
		c.setCaseID(1L);
		c.setBenRegID(35130L);
		c.setBeneficiaryID(AMRIT_ID);
		c.setVanID(409);
		c.setStatus(CaseStatus.PENDING_INITIAL);
		when(caseRepo.findById(1L)).thenReturn(Optional.of(c));
		when(signer.configured()).thenReturn(true);
	}

	private static StoredDocument document(long id, Long beneficiaryID, String s3Key) {
		return new StoredDocument(id, beneficiaryID, "CAD", "application/pdf", "CAD.pdf", s3Key);
	}

	@Test
	void givesShortLivedLinkForOwnDocument() {
		when(repo.findDocument(31L)).thenReturn(Optional.of(document(31, AMRIT_ID, "docs/226674732164/CAD.pdf")));
		when(signer.link("docs/226674732164/CAD.pdf", Duration.ofMinutes(5))).thenReturn("https://signed");

		DocumentDownloadResponse r = service.link(DOCTOR, 1L, 31L);

		assertEquals("https://signed", r.getDownloadUrl());
		assertEquals(300, r.getExpiresInSeconds());
		assertEquals("CAD", r.getDocumentType());
		assertEquals("application/pdf", r.getContentType());
	}

	@Test
	void documentOfAnotherBeneficiaryIsNotFound() {
		when(repo.findDocument(32L)).thenReturn(Optional.of(document(32, 111L, "docs/other.pdf")));

		NotFoundException e = assertThrows(NotFoundException.class, () -> service.link(DOCTOR, 1L, 32L));
		assertEquals(CaseDocumentService.DOCUMENT_NOT_FOUND, e.getMessage());
		verify(signer, never()).link(any(), any());
	}

	@Test
	void missingDocumentIsNotFound() {
		when(repo.findDocument(33L)).thenReturn(Optional.empty());
		assertThrows(NotFoundException.class, () -> service.link(DOCTOR, 1L, 33L));
	}

	@Test
	void documentNotYetInS3IsNotAvailable() {
		when(repo.findDocument(34L)).thenReturn(Optional.of(document(34, AMRIT_ID, null)));

		NotFoundException e = assertThrows(NotFoundException.class, () -> service.link(DOCTOR, 1L, 34L));
		assertEquals(CaseDocumentService.NOT_AVAILABLE, e.getMessage());
	}

	@Test
	void noBucketConfiguredIsNotAvailable() {
		when(signer.configured()).thenReturn(false);
		when(repo.findDocument(31L)).thenReturn(Optional.of(document(31, AMRIT_ID, "docs/x.pdf")));

		assertEquals(CaseDocumentService.NOT_AVAILABLE,
				assertThrows(NotFoundException.class, () -> service.link(DOCTOR, 1L, 31L)).getMessage());
	}

	@Test
	void caseOfAnotherCampIsNotFoundBeforeLookingAtTheDocument() {
		assertThrows(NotFoundException.class, () -> service.link(DOCTOR, 99L, 31L));
		verify(repo, never()).findDocument(any());
	}
}
