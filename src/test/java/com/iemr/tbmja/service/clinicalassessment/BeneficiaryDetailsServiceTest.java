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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.BeneficiaryDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ChiefComplaintDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.PrescribedDrugDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ProfileDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ScreeningDetails;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.BeneficiaryDetailsRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceOrderRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.OpdVisitRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitChild;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitSummary;

class BeneficiaryDetailsServiceTest {

	private static final int DOCTOR = 2541;
	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 20, 10, 0);

	private DoctorAccessService access;
	private ClinicalAssessmentCaseRepo caseRepo;
	private BeneficiaryDetailsRepo repo;
	private BeneficiaryDetailsService service;

	@BeforeEach
	void setUp() {
		access = mock(DoctorAccessService.class);
		caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		repo = mock(BeneficiaryDetailsRepo.class);
		service = new BeneficiaryDetailsService(new CaseAccessService(access, caseRepo), repo);
		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409, 410));
	}

	private static ClinicalAssessmentCase caseOf(long id, int van, CaseStatus status, Long beneficiaryID) {
		ClinicalAssessmentCase c = new ClinicalAssessmentCase();
		c.setCaseID(id);
		c.setBenRegID(35130L);
		c.setBeneficiaryID(beneficiaryID);
		c.setVanID(van);
		c.setStatus(status);
		c.setProviderServiceMapID(1728);
		return c;
	}

	private static ProfileDetails profile(Long beneficiaryID, LocalDate dob) {
		return new ProfileDetails(35130L, beneficiaryID, null, null, "Sunita", null, "Gunn", null, "FEMALE", dob, null,
				null, null, null, null, null, null, null, null, null, null, "8707070070", List.of(), null, null, null, AT);
	}

	@Test
	void caseOfAnotherCampIsNotFound() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 407, CaseStatus.PENDING_INITIAL, 9L)));

		NotFoundException e = assertThrows(NotFoundException.class, () -> service.details(DOCTOR, 1L, null, TODAY));
		assertEquals("Case not found.", e.getMessage());
		verify(repo, never()).findScreenings(anyLong(), anyLong());
	}

	@Test
	void missingWithdrawnOrDeletedCaseIsNotFound() {
		when(caseRepo.findById(1L)).thenReturn(Optional.empty());
		ClinicalAssessmentCase withdrawn = caseOf(2, 409, CaseStatus.WITHDRAWN, 9L);
		when(caseRepo.findById(2L)).thenReturn(Optional.of(withdrawn));
		ClinicalAssessmentCase deleted = caseOf(3, 409, CaseStatus.PENDING_INITIAL, 9L);
		deleted.setDeleted(true);
		when(caseRepo.findById(3L)).thenReturn(Optional.of(deleted));

		assertThrows(NotFoundException.class, () -> service.details(DOCTOR, 1L, null, TODAY));
		assertThrows(NotFoundException.class, () -> service.details(DOCTOR, 2L, null, TODAY));
		assertThrows(NotFoundException.class, () -> service.details(DOCTOR, 3L, null, TODAY));
	}

	@Test
	void notADoctorIsForbidden() {
		when(access.allowedCampIDs(9, null)).thenThrow(new ForbiddenException("no"));
		assertThrows(ForbiddenException.class, () -> service.details(9, 1L, null, TODAY));
	}

	@Test
	void completedCaseIsVisible() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.COMPLETED, 9L)));
		when(repo.findProfile(35130L)).thenReturn(Optional.empty());

		BeneficiaryDetailsResponse r = service.details(DOCTOR, 1L, null, TODAY);
		assertEquals(1L, r.getCaseID());
		assertNull(r.getProfile());
	}

	@Test
	void assemblesAllSections() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.PENDING_INITIAL, null)));
		when(repo.findProfile(35130L)).thenReturn(Optional.of(profile(827963652052L, LocalDate.of(1981, 6, 1))));
		when(repo.findStopTbVisits(35130L)).thenReturn(visits(5L, 4L));
		when(repo.findOpdVisits(35130L, 5L, 1728)).thenReturn(List.of(new OpdVisitRow(70L, AT, 2, 5L, "New", "OPD"),
				new OpdVisitRow(60L, AT.minusDays(9), 1, 4L, "New", "OPD")));
		when(repo.findChiefComplaints(List.of(70L, 60L))).thenReturn(
				List.of(new VisitChild<>(70L, new ChiefComplaintDetails("Cough", 3, "Weeks", null))));
		when(repo.findPrescribedDrugs(List.of(70L, 60L))).thenReturn(List.of(new VisitChild<>(60L,
				new PrescribedDrugDetails("Paracetamol", null, "Tablet", "500mg", "1", "Oral", "TDS", "5", "Days", null,
						null, 15))));
		when(repo.findPrescriptions(any())).thenReturn(List.of());
		when(repo.findDeviceOrders(827963652052L, 5L)).thenReturn(List.of(
				new DeviceOrderRow(5L, "O-1", "MTB_PLUS", "COMPLETED", "MOLBIO", 409, 5L, AT, null, null),
				new DeviceOrderRow(4L, "O-0", "XRAY_CHEST", "PENDING", "QURE", 409, 4L, AT.minusDays(1), null, null)));
		DeviceResultDetails mtb = new DeviceResultDetails("MTB_PLUS", "TB Positive", null, NaatState.POSITIVE, "DONE",
				true, null, null, AT);
		DeviceResultDetails rif = new DeviceResultDetails("MDR_RIF", "RIF not detected", null, null, "DONE", null, null,
				false, AT);
		when(repo.findDocuments(827963652052L)).thenReturn(List.of(
				new DocumentRow("O-0", 4L, "XRAY_CHEST",
						new DocumentDetails(31L, "XRAY_CHEST", "PRIMARY_CAPTURE", "image/png", "XRAY_CHEST.png", AT, true)),
				new DocumentRow(null, 5L, "MDR_RIF",
						new DocumentDetails(32L, "MDR_RIF_REPORT", "REPORT", "application/pdf", "R.pdf", AT, false)),
				new DocumentRow(null, 4L, "MTB",
						new DocumentDetails(33L, "MTB_REPORT", "REPORT", "application/pdf", "M.pdf", AT, false)),
				new DocumentRow(null, 999L, "XRAY_CHEST",
						new DocumentDetails(34L, "CAD", "REPORT", "application/pdf", "C.pdf", AT, false))));
		when(repo.findDeviceResults(List.of("O-1", "O-0")))
				.thenReturn(List.of(new DeviceResultRow("O-1", mtb), new DeviceResultRow("O-1", rif)));

		BeneficiaryDetailsResponse r = service.details(DOCTOR, 1L, null, TODAY);

		assertEquals(5L, r.getVisitCode(), "newest screening's visit when none is asked for");
		assertEquals(List.of(5L, 4L), r.getVisits().stream().map(VisitSummary::getVisitCode).toList());
		assertEquals("Sunita Gunn", r.getProfile().getFullName());
		assertEquals(45, r.getProfile().getAge());
		assertEquals(2, r.getOpdVisits().size());
		assertEquals("Cough", r.getOpdVisits().get(0).getChiefComplaints().get(0).getComplaint());
		assertTrue(r.getOpdVisits().get(0).getDrugs().isEmpty());
		assertEquals("Paracetamol", r.getOpdVisits().get(1).getDrugs().get(0).getDrugName());
		assertEquals(List.of(mtb, rif), r.getDeviceOrders().get(0).getResults(), "both tests of the MTB_PLUS order");
		assertTrue(r.getDeviceOrders().get(1).getResults().isEmpty(), "pending X-ray has no result yet");
		assertEquals(List.of(31L), r.getDeviceOrders().get(1).getDocuments().stream().map(DocumentDetails::getDocumentID).toList(),
				"by external order ID; the MTB report pointing at the X-ray's row ID is not accepted");
		assertEquals(List.of(32L), r.getDeviceOrders().get(0).getDocuments().stream().map(DocumentDetails::getDocumentID).toList(),
				"older document matched by row ID: MDR_RIF report under the MTB_PLUS order");
		verify(repo).findTbSuspected(35130L, 827963652052L, 5L);
		verify(repo).findTbConfirmed(35130L, 827963652052L, 5L);
	}

	@Test
	void withoutAmritIdThereAreNoDeviceOrders() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.PENDING_INITIAL, null)));
		when(repo.findProfile(35130L)).thenReturn(Optional.of(profile(null, null)));
		when(repo.findStopTbVisits(35130L)).thenReturn(visits(5L, 4L));

		BeneficiaryDetailsResponse r = service.details(DOCTOR, 1L, null, TODAY);

		assertTrue(r.getDeviceOrders().isEmpty());
		assertTrue(r.getOpdVisits().isEmpty());
		assertNull(r.getProfile().getAge());
		verify(repo, never()).findDeviceOrders(any(), any());
		verify(repo).findTbSuspected(35130L, null, 5L);
	}

	@Test
	void visitAskedForIsShown() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.PENDING_INITIAL, 9L)));
		when(repo.findScreenings(35130L, 7L)).thenReturn(List.of(screening(7L)));
		when(repo.findStopTbVisits(35130L)).thenReturn(visits(7L));
		when(repo.visitHasRecords(35130L, 9L, 7L)).thenReturn(true);

		BeneficiaryDetailsResponse r = service.details(DOCTOR, 1L, 7L, TODAY);

		assertEquals(7L, r.getVisitCode());
		assertEquals(1, r.getScreenings().size());
		assertEquals(1, r.getVisits().size(), "the picker still lists every visit");
		verify(repo).findDeviceOrders(9L, 7L);
		verify(repo).findTbConfirmed(35130L, 9L, 7L);
	}

	@Test
	void draftEditableOnlyForTheDoctorHoldingTheReview() {
		ClinicalAssessmentCase mine = caseOf(1, 409, CaseStatus.IN_REVIEW, 9L);
		mine.setLockedBy(DOCTOR);
		when(caseRepo.findById(1L)).thenReturn(Optional.of(mine));
		assertTrue(service.details(DOCTOR, 1L, null, TODAY).isDraftEditable());

		ClinicalAssessmentCase othersReview = caseOf(2, 409, CaseStatus.IN_REVIEW, 9L);
		othersReview.setLockedBy(2600);
		when(caseRepo.findById(2L)).thenReturn(Optional.of(othersReview));
		assertFalse(service.details(DOCTOR, 2L, null, TODAY).isDraftEditable());

		ClinicalAssessmentCase pending = caseOf(3, 409, CaseStatus.PENDING_INITIAL, 9L);
		when(caseRepo.findById(3L)).thenReturn(Optional.of(pending));
		assertFalse(service.details(DOCTOR, 3L, null, TODAY).isDraftEditable(), "not in review: click Review first");
	}

	@Test
	void visitWithNoRecordsOfTheBeneficiaryIsNotFound() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.PENDING_INITIAL, 9L)));

		NotFoundException e = assertThrows(NotFoundException.class, () -> service.details(DOCTOR, 1L, 123L, TODAY));
		assertEquals("Visit not found for this beneficiary.", e.getMessage());
		verify(repo, never()).findScreenings(anyLong(), anyLong());
	}

	@Test
	void visitOfTheCaseIsCheckedWithTheAmritIdFromTheRegistration() {
		ClinicalAssessmentCase c = caseOf(1, 409, CaseStatus.IN_REVIEW, null);
		when(repo.findProfile(35130L)).thenReturn(Optional.of(profile(827963652052L, null)));
		when(repo.visitHasRecords(35130L, 827963652052L, 7L)).thenReturn(true);

		assertTrue(service.isVisitOf(c, 7L));
		assertFalse(service.isVisitOf(c, 8L));
	}

	@Test
	void withoutAnyScreeningVisitOnlyTheProfileIsFilled() {
		when(caseRepo.findById(1L)).thenReturn(Optional.of(caseOf(1, 409, CaseStatus.PENDING_INITIAL, 9L)));
		when(repo.findProfile(35130L)).thenReturn(Optional.of(profile(9L, null)));
		when(repo.findStopTbVisits(35130L)).thenReturn(List.of());

		BeneficiaryDetailsResponse r = service.details(DOCTOR, 1L, null, TODAY);

		assertNull(r.getVisitCode());
		assertEquals("Sunita Gunn", r.getProfile().getFullName());
		assertTrue(r.getVisits().isEmpty());
		assertTrue(r.getScreenings().isEmpty());
		assertTrue(r.getDeviceOrders().isEmpty());
		assertTrue(r.getTbSuspected().isEmpty());
		verify(repo, never()).findScreenings(anyLong(), anyLong());
		verify(repo, never()).findDeviceOrders(any(), any());
	}

	private static List<VisitSummary> visits(Long... visitCodes) {
		List<VisitSummary> result = new java.util.ArrayList<>();
		for (Long visitCode : visitCodes) {
			result.add(new VisitSummary(visitCode, AT, 409));
		}
		return result;
	}

	private static ScreeningDetails screening(long visitCode) {
		ScreeningDetails screening = new ScreeningDetails();
		screening.setScreeningID(1L);
		screening.setVisitCode(visitCode);
		return screening;
	}
}
