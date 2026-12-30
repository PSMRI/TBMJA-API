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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCardRow;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.OutcomeSubCondition;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentView;
import com.iemr.tbmja.dto.clinicalassessment.CaseDetailsResponse;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.CaseListRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;

class CaseReviewServiceTest {

	private static final int DOCTOR = 2541;
	private static final int OTHER = 2539;
	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final LocalDateTime LOCKED_AT = LocalDateTime.of(2026, 11, 26, 9, 0);

	private DoctorAccessService access;
	private ClinicalAssessmentCaseRepo caseRepo;
	private CaseListRepo caseListRepo;
	private ClinicalAssessmentRepo assessmentRepo;
	private DoctorAccessRepo doctorAccessRepo;
	private CaseReviewService service;

	@BeforeEach
	void setUp() {
		access = mock(DoctorAccessService.class);
		caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		caseListRepo = mock(CaseListRepo.class);
		assessmentRepo = mock(ClinicalAssessmentRepo.class);
		doctorAccessRepo = mock(DoctorAccessRepo.class);
		service = new CaseReviewService(new CaseAccessService(access, caseRepo), caseRepo, caseListRepo,
				assessmentRepo, mock(RetestRequestRepo.class), doctorAccessRepo, mock(CxrAnnotationService.class), 1440);
		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409));
		ClinicalAssessmentCase c = new ClinicalAssessmentCase();
		c.setCaseID(1L);
		c.setVanID(409);
		c.setStatus(CaseStatus.PENDING_INITIAL);
		when(caseRepo.findById(1L)).thenReturn(Optional.of(c));
		when(doctorAccessRepo.findUserName(DOCTOR)).thenReturn("chetan03");
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.empty());
	}

	private static CaseCardRow row(CaseStatus status, CaseStatus before, Integer lockedBy) {
		return new CaseCardRow(1L, status, before, LocalDateTime.of(2026, 11, 20, 10, 0), null, null, 409, "Camp 409",
				true, false, false, false, null, null, true, false, lockedBy, lockedBy == null ? null : "Kilo Doctor",
				lockedBy == null ? null : LOCKED_AT, 35130L, 9L, null, "Sunita", null, "Gunn", "FEMALE", null, null,
				null, null, null, null, null, null);
	}

	@Test
	void viewChangesNothingAndShowsDraftReadOnly() {
		when(caseListRepo.findCard(1L)).thenReturn(Optional.of(row(CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, OTHER)));
		ClinicalAssessment draft = new ClinicalAssessment();
		draft.setAssessmentID(5L);
		draft.setIsDraft(true);
		draft.setVisitNo(1);
		draft.setCxrInterpretation("Upper lobe opacity");
		draft.setCxrInterpretationCategories("[\"LUNG_OPACITIES\"]");
		draft.setCxrInterpretationSubOptions("{\"LUNG_OPACITIES\":[\"NODULAR_OPACITY\"]}");
		draft.setCxrOtherFindings("Old rib fracture");
		draft.setAdviceNone(true);
		draft.setSeverityGrade("Moderate");
		draft.setAbnormalityLocationOtherSites("{\"LUNG_OPACITIES\":\"Spine\"}");
		draft.setOutcomeSubConditions(Set.of(OutcomeSubCondition.EPTB_CNS));
		draft.setOtherNonRespiratoryCondition("Thyroid nodule");
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.of(draft));

		CaseDetailsResponse r = service.details(DOCTOR, 1L, TODAY);

		assertTrue(r.getCard().getInReview().isInReview());
		assertFalse(r.getCard().getInReview().isMine());
		assertEquals(LOCKED_AT.plusDays(1), r.getCard().getInReview().getLockedUntil());
		assertEquals("Upper lobe opacity", r.getDraft().getCxrInterpretation());
		assertEquals("[\"LUNG_OPACITIES\"]", r.getDraft().getCxrInterpretationCategories());
		assertEquals("{\"LUNG_OPACITIES\":[\"NODULAR_OPACITY\"]}", r.getDraft().getCxrInterpretationSubOptions());
		assertEquals("Old rib fracture", r.getDraft().getCxrOtherFindings());
		assertTrue(r.getDraft().isAdviceNone());
		assertEquals("Moderate", r.getDraft().getSeverityGrade());
		assertEquals("{\"LUNG_OPACITIES\":\"Spine\"}", r.getDraft().getAbnormalityLocationOtherSites());
		assertEquals(Set.of(OutcomeSubCondition.EPTB_CNS), r.getDraft().getOutcomeSubConditions());
		assertEquals("Thyroid nodule", r.getDraft().getOtherNonRespiratoryCondition());
		assertTrue(r.getDraft().isDraft());
		assertNull(r.getDraft().getVisitNo(), "a draft has no visit number yet");
		assertFalse(r.isDraftEditable());
		verify(caseRepo, never()).takeReview(anyLong(), anyInt(), anyInt(), anyString());
	}

	@Test
	void reviewTakesTheCase() {
		when(caseRepo.takeReview(1L, DOCTOR, 1440, "chetan03")).thenReturn(1);
		when(caseListRepo.findCard(1L)).thenReturn(Optional.of(row(CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, DOCTOR)));

		CaseDetailsResponse r = service.review(DOCTOR, 1L, TODAY);

		assertTrue(r.getCard().getInReview().isMine());
		assertTrue(r.isDraftEditable());
		assertNull(r.getDraft());
	}

	@Test
	void reviewHeldByAnotherDoctorIs409WithNameAndTime() {
		when(caseRepo.takeReview(1L, DOCTOR, 1440, "chetan03")).thenReturn(0);
		when(caseListRepo.findCard(1L)).thenReturn(Optional.of(row(CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, OTHER)));

		ConflictException e = assertThrows(ConflictException.class, () -> service.review(DOCTOR, 1L, TODAY));
		assertEquals("In review by Dr Kilo Doctor until 27 Nov 2026, 09:00 AM.", e.getMessage());
	}

	@Test
	void reviewOfCompletedCaseIs409() {
		when(caseRepo.takeReview(any(), any(), anyInt(), any())).thenReturn(0);
		when(caseListRepo.findCard(1L)).thenReturn(Optional.of(row(CaseStatus.COMPLETED, null, null)));

		assertEquals(CaseReviewService.ALREADY_COMPLETED,
				assertThrows(ConflictException.class, () -> service.review(DOCTOR, 1L, TODAY)).getMessage());
	}

	@Test
	void lockCaseTakesAFreeOrOwnCase() {
		when(caseRepo.takeReview(1L, DOCTOR, 1440, "chetan03")).thenReturn(1);

		service.lockCase(DOCTOR, 1L, TODAY);

		verify(caseRepo).takeReview(1L, DOCTOR, 1440, "chetan03");
	}

	@Test
	void lockCaseHeldByAnotherDoctorIs409WithNameAndTime() {
		when(caseRepo.takeReview(1L, DOCTOR, 1440, "chetan03")).thenReturn(0);
		when(caseListRepo.findCard(1L)).thenReturn(Optional.of(row(CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, OTHER)));

		ConflictException e = assertThrows(ConflictException.class, () -> service.lockCase(DOCTOR, 1L, TODAY));
		assertEquals("In review by Dr Kilo Doctor until 27 Nov 2026, 09:00 AM.", e.getMessage());
	}

	@Test
	void reviewOfCaseOutsideTheDoctorsCampsIs404() {
		assertThrows(NotFoundException.class, () -> service.review(DOCTOR, 99L, TODAY));
		verify(caseRepo, never()).takeReview(anyLong(), anyInt(), anyInt(), anyString());
	}

	@Test
	void previousAssessmentsNewestFirst() {
		ClinicalAssessment v2 = new ClinicalAssessment();
		v2.setAssessmentID(8L);
		v2.setIsDraft(false);
		v2.setVisitNo(2);
		v2.setDoctorName("Dr Kilo");
		v2.setOutcome(AssessmentOutcome.values()[0]);
		v2.setAdviceNaat(true);
		v2.setSubmittedAt(LOCKED_AT);
		when(assessmentRepo.findByCaseIDAndIsDraftFalseAndDeletedFalseOrderByVisitNoDesc(1L)).thenReturn(List.of(v2));

		List<AssessmentView> visits = service.previousAssessments(DOCTOR, 1L, null);

		assertEquals(1, visits.size());
		assertEquals(2, visits.get(0).getVisitNo());
		assertFalse(visits.get(0).isDraft());
		assertTrue(visits.get(0).isAdviceNaat());
		assertFalse(visits.get(0).isAdviceRepeatCxr());
	}

	@Test
	void draftComesBeforeTheSubmittedAssessments() {
		ClinicalAssessment draft = new ClinicalAssessment();
		draft.setAssessmentID(9L);
		draft.setIsDraft(true);
		draft.setVisitNo(2);
		ClinicalAssessment v1 = new ClinicalAssessment();
		v1.setAssessmentID(5L);
		v1.setIsDraft(false);
		v1.setVisitNo(1);
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.of(draft));
		when(assessmentRepo.findByCaseIDAndIsDraftFalseAndDeletedFalseOrderByVisitNoDesc(1L)).thenReturn(List.of(v1));

		List<AssessmentView> all = service.previousAssessments(DOCTOR, 1L, null);

		assertEquals(2, all.size());
		assertTrue(all.get(0).isDraft());
		assertEquals(null, all.get(0).getVisitNo());
		assertFalse(all.get(1).isDraft());
		assertEquals(1, all.get(1).getVisitNo());
	}

	@Test
	void previousAssessmentsOfOneVisit() {
		ClinicalAssessment draft = new ClinicalAssessment();
		draft.setAssessmentID(9L);
		draft.setIsDraft(true);
		draft.setVisitNo(3);
		draft.setVisitCode(300L);
		ClinicalAssessment v2 = new ClinicalAssessment();
		v2.setAssessmentID(6L);
		v2.setIsDraft(false);
		v2.setVisitNo(2);
		v2.setVisitCode(200L);
		ClinicalAssessment v1 = new ClinicalAssessment();
		v1.setAssessmentID(5L);
		v1.setIsDraft(false);
		v1.setVisitNo(1);
		v1.setVisitCode(100L);
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.of(draft));
		when(assessmentRepo.findByCaseIDAndIsDraftFalseAndDeletedFalseOrderByVisitNoDesc(1L))
				.thenReturn(List.of(v2, v1));

		List<AssessmentView> ofVisit = service.previousAssessments(DOCTOR, 1L, 200L);

		assertEquals(1, ofVisit.size());
		assertEquals(6L, ofVisit.get(0).getAssessmentID());
		assertEquals(200L, ofVisit.get(0).getVisitCode());
		assertTrue(service.previousAssessments(DOCTOR, 1L, 999L).isEmpty(), "no assessment of that visit");
	}
}
