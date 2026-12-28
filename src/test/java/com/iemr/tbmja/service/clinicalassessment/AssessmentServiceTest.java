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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.SubmitResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.dto.clinicalassessment.annotation.CxrAnnotationRequest;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationItem;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;
import com.iemr.tbmja.repo.iemr.DiagnosticResultRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.AssessmentRules;

class AssessmentServiceTest {

	private static final int DOCTOR = 2541;
	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 15, 0);
	private static final String NOTES = "Persistent cough for 3 weeks";
	private static final Long VISIT = 9050471001L;

	private ClinicalAssessmentCaseRepo caseRepo;
	private ClinicalAssessmentRepo assessmentRepo;
	private RetestRequestRepo retestRepo;
	private CaseReviewService caseReviewService;
	private CxrAnnotationService annotationService;
	private BeneficiaryDetailsService beneficiaryDetailsService;
	private DiagnosticResultRepo diagnosticResultRepo;
	private AssessmentService service;
	private ClinicalAssessmentCase theCase;

	@BeforeEach
	void setUp() {
		DoctorAccessService access = mock(DoctorAccessService.class);
		caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		assessmentRepo = mock(ClinicalAssessmentRepo.class);
		retestRepo = mock(RetestRequestRepo.class);
		caseReviewService = mock(CaseReviewService.class);
		DoctorAccessRepo doctorRepo = mock(DoctorAccessRepo.class);
		CaseEvidenceRepo clock = mock(CaseEvidenceRepo.class);
		annotationService = mock(CxrAnnotationService.class);
		beneficiaryDetailsService = mock(BeneficiaryDetailsService.class);
		diagnosticResultRepo = mock(DiagnosticResultRepo.class);
		service = new AssessmentService(new CaseAccessService(access, caseRepo), caseReviewService, caseRepo,
				assessmentRepo, retestRepo, doctorRepo, clock, annotationService, beneficiaryDetailsService,
				diagnosticResultRepo);

		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409));
		theCase = new ClinicalAssessmentCase();
		theCase.setCaseID(1L);
		theCase.setBenRegID(35130L);
		theCase.setVanID(409);
		theCase.setBeneficiaryID(947705813085L);
		theCase.setStatus(CaseStatus.IN_REVIEW);
		theCase.setXrayState(XrayState.ABNORMAL);
		theCase.setEvidenceUpdatedAt(NOW.minusDays(2));
		when(caseRepo.findById(1L)).thenReturn(Optional.of(theCase));
		when(beneficiaryDetailsService.isVisitOf(theCase, VISIT)).thenReturn(true);
		when(caseRepo.finishReview(eq(1L), eq(DOCTOR), anyString(), any(), anyString())).thenReturn(1);
		when(clock.databaseNow()).thenReturn(NOW);
		DoctorAccessRepo.Doctor doctor = new DoctorAccessRepo.Doctor() {
			public String getUserName() {
				return "chetan03";
			}

			public String getFullName() {
				return "chetan saroya";
			}

			public String getSpecialisation() {
				return "Pulmonology";
			}
		};
		when(doctorRepo.findDoctor(DOCTOR)).thenReturn(doctor);
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.empty());
		when(assessmentRepo.save(any())).thenAnswer(i -> {
			ClinicalAssessment a = i.getArgument(0);
			if (a.getAssessmentID() == null) {
				a.setAssessmentID(55L);
			}
			return a;
		});
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(new ArrayList<>());
	}

	private static AssessmentRequest inconclusive(AssessmentAdvice... advice) {
		return new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "Right upper zone opacity", NOTES, AssessmentOutcome.INCONCLUSIVE,
				Set.of(advice), null, null, null);
	}

	@Test
	void draftLocksTheCaseForTheDoctorBeforeSaving() {
		service.saveDraft(DOCTOR, 1L,
				new AssessmentRequest(VISIT, null, null, null, null, "half", null, null, null, null, null), TODAY);

		InOrder order = inOrder(caseReviewService, assessmentRepo);
		order.verify(caseReviewService).lockCase(DOCTOR, 1L, TODAY);
		order.verify(assessmentRepo).save(any());
	}

	@Test
	void draftOnACaseLockedByAnotherDoctorIs409() {
		doThrow(new ConflictException("In review by Dr other.")).when(caseReviewService).lockCase(DOCTOR, 1L, TODAY);

		ConflictException e = assertThrows(ConflictException.class, () -> service.saveDraft(DOCTOR, 1L,
				new AssessmentRequest(VISIT, null, null, null, null, "half", null, null, null, null, null), TODAY));
		assertEquals("In review by Dr other.", e.getMessage());
		verify(assessmentRepo, never()).save(any());
	}

	@Test
	void visitOfAnotherBeneficiaryIs400OnDraftAndSubmit() {
		AssessmentRequest otherVisit = inconclusive(AssessmentAdvice.NAAT);
		otherVisit.setVisitCode(123L);

		BadRequestException onDraft = assertThrows(BadRequestException.class,
				() -> service.saveDraft(DOCTOR, 1L, otherVisit, TODAY));
		BadRequestException onSubmit = assertThrows(BadRequestException.class,
				() -> service.submit(DOCTOR, 1L, otherVisit, TODAY));

		assertEquals(AssessmentService.VISIT_NOT_OF_CASE, onDraft.getMessage());
		assertEquals(AssessmentService.VISIT_NOT_OF_CASE, onSubmit.getMessage());
		verify(assessmentRepo, never()).save(any());
	}

	@Test
	void draftIsCreatedPartlyFilledWithTodayAndDoctor() {
		when(assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(1L)).thenReturn(0L);

		service.saveDraft(DOCTOR, 1L, new AssessmentRequest(VISIT, null, true, "XRAY-ORDER-1", null, "half written", null, null, null, null, null),
				TODAY);

		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		ClinicalAssessment a = saved.getValue();
		assertTrue(a.getIsDraft());
		assertEquals(TODAY, a.getAssessmentDate());
		assertEquals(1, a.getVisitNo());
		assertEquals("chetan saroya", a.getDoctorName());
		assertEquals("Pulmonology", a.getSpecialisation());
		assertTrue(a.getCxrAvailable());
		assertEquals("half written", a.getClinicalNotes());
		assertEquals(VISIT, a.getVisitCode());
		assertEquals("D", a.getDownSynced());
		verify(caseRepo, never()).finishReview(anyLong(), anyInt(), anyString(), any(), anyString());
		verify(caseReviewService).details(DOCTOR, 1L, TODAY);
	}

	@Test
	void submitTurnsDraftIntoVisitAndSendsRetests() {
		ClinicalAssessment draft = new ClinicalAssessment();
		draft.setAssessmentID(50L);
		draft.setIsDraft(true);
		when(assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(1L))
				.thenReturn(Optional.of(draft));
		when(assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(1L)).thenReturn(1L);

		SubmitResponse r = service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT, AssessmentAdvice.REPEAT_CXR),
				TODAY);

		assertEquals(new SubmitResponse(1L, 50L, 2, VISIT, "XRAY-ORDER-1", CaseStatus.PENDING_RE_REVIEW,
				List.of(RetestTestType.XRAY, RetestTestType.NAAT)), r);
		assertFalse(draft.getIsDraft());
		assertEquals(NOW, draft.getSubmittedAt());
		assertEquals(CaseStatus.PENDING_RE_REVIEW, draft.getResultingStatus());
		assertEquals("N", draft.getDownSynced());
		ArgumentCaptor<RetestRequest> retests = ArgumentCaptor.forClass(RetestRequest.class);
		verify(retestRepo, org.mockito.Mockito.times(2)).save(retests.capture());
		RetestRequest naat = retests.getAllValues().get(1);
		assertEquals(RetestTestType.NAAT, naat.getTestType());
		assertEquals(RetestStatus.REQUESTED, naat.getStatus());
		assertEquals(409, naat.getVanID());
		assertEquals(50L, naat.getAssessmentID());
		assertEquals(NOW, naat.getRequestedAt());
		verify(caseRepo).finishReview(1L, DOCTOR, "PENDING_RE_REVIEW", "INCONCLUSIVE", "chetan03");
	}

	@Test
	void openRetestOfSameTypeIsNotDuplicated() {
		RetestRequest openNaat = new RetestRequest();
		openNaat.setTestType(RetestTestType.NAAT);
		openNaat.setStatus(RetestStatus.REQUESTED);
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(new ArrayList<>(List.of(openNaat)));

		service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY);

		verify(retestRepo, never()).save(any());
	}

	@Test
	void finalAnswerCancelsOpenRetests() {
		RetestRequest delivered = new RetestRequest();
		delivered.setTestType(RetestTestType.XRAY);
		delivered.setStatus(RetestStatus.ORDERED);
		delivered.setDownSynced("P");
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(new ArrayList<>(List.of(delivered)));

		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "Clear lungs", NOTES,
				AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		assertEquals(RetestStatus.CANCELLED, delivered.getStatus());
		assertEquals("U", delivered.getDownSynced(), "sent to the camp again");
		verify(caseRepo).finishReview(1L, DOCTOR, "COMPLETED", "NORMAL", "chetan03");
	}

	@Test
	void inadequateXrayOfPregnantWomanCompletesWithoutRetestAndKeepsWhyListed() {
		theCase.setIsPregnant(true);
		theCase.setReasonAbnormalCxr(true);

		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null,
				null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		assertTrue(r.getRetestRequests().isEmpty());
		verify(retestRepo, never()).save(any());
		verify(caseRepo).finishReview(1L, DOCTOR, "COMPLETED", null, "chetan03");
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertEquals(AssessmentRules.NO_REPEAT_PREGNANT_REMARK, saved.getValue().getRemarks());
		assertTrue(saved.getValue().getIsPregnant());
		assertTrue(saved.getValue().getReasonAbnormalCxr());
		assertFalse(saved.getValue().getReasonChild());
	}

	@Test
	void pregnantWomanWithoutXrayMarkedNotAdequateCompletes() {
		theCase.setXrayState(XrayState.NOT_DONE);
		theCase.setIsPregnant(true);

		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null,
				null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		verify(retestRepo, never()).save(any());
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertFalse(saved.getValue().getCxrAvailable());
		assertFalse(saved.getValue().getCxrQualityAdequate(), "the doctor's 'not adequate' is kept");
	}

	@Test
	void childsCxrMarkedAdequateIsSubmittedWithTheInterpretation() {
		when(beneficiaryDetailsService.dateOfBirth(35130L)).thenReturn(TODAY.minusYears(8));

		SubmitResponse r = service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY);

		assertEquals(CaseStatus.PENDING_RE_REVIEW, r.getStatus());
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertTrue(saved.getValue().getCxrQualityAdequate());
		assertEquals("Right upper zone opacity", saved.getValue().getCxrInterpretation());
	}

	@Test
	void pregnantWomansCxrMarkedAdequateIsSubmittedWithTheInterpretation() {
		theCase.setIsPregnant(true);

		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1",
				"Clear lungs", NOTES, AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertEquals("Clear lungs", saved.getValue().getCxrInterpretation());
		assertEquals(AssessmentOutcome.NORMAL, saved.getValue().getOutcome());
	}

	@Test
	void inadequateXrayKeepsFixedRemarkAndAsksXray() {
		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null,
				null, null), TODAY);

		assertEquals(List.of(RetestTestType.XRAY), r.getRetestRequests());
		ArgumentCaptor<RetestRequest> retest = ArgumentCaptor.forClass(RetestRequest.class);
		verify(retestRepo).save(retest.capture());
		assertEquals("Quality of CXR is inadequate and needs to get CXR done again", retest.getValue().getReason());
		verify(caseRepo).finishReview(eq(1L), eq(DOCTOR), eq("PENDING_RE_REVIEW"), eq(null), anyString());
	}

	@Test
	void incompleteFormIsSavedAsSent() {
		SubmitResponse r = service.submit(DOCTOR, 1L,
				new AssessmentRequest(VISIT, null, true, null, null, null, null, null, null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertEquals(TODAY, saved.getValue().getAssessmentDate(), "no date sent: today");
		assertNull(saved.getValue().getCxrInterpretation());
		assertNull(saved.getValue().getOutcome());
	}

	@Test
	void childsRepeatCxrAdviceSendsNoXrayRetest() {
		when(beneficiaryDetailsService.dateOfBirth(35130L)).thenReturn(TODAY.minusYears(8));

		SubmitResponse r = service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT, AssessmentAdvice.REPEAT_CXR),
				TODAY);

		assertEquals(CaseStatus.PENDING_RE_REVIEW, r.getStatus());
		assertEquals(List.of(RetestTestType.NAAT), r.getRetestRequests());
	}

	@Test
	void pregnantWomansOnlyRepeatCxrAdviceCompletesTheCase() {
		theCase.setIsPregnant(true);

		SubmitResponse r = service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.REPEAT_CXR), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		assertEquals(List.of(), r.getRetestRequests());
		verify(retestRepo, never()).save(any());
	}

	@Test
	void tooLongRemarksWithInadequateCxrIs400AndSavesNothing() {
		String remarks = "x".repeat(190);

		BadRequestException e = assertThrows(BadRequestException.class, () -> service.submit(DOCTOR, 1L,
				new AssessmentRequest(VISIT, TODAY, false, null, null, null, null, null, null, remarks, null), TODAY));

		assertEquals(AssessmentRules.REMARKS_TOO_LONG, e.getMessage());
		verify(assessmentRepo, never()).save(any());
		verify(caseRepo, never()).finishReview(anyLong(), anyInt(), anyString(), any(), anyString());
	}

	@Test
	void submitLocksTheCaseThenEndsTheReview() {
		service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY);

		InOrder order = inOrder(caseReviewService, assessmentRepo, caseRepo);
		order.verify(caseReviewService).lockCase(DOCTOR, 1L, TODAY);
		order.verify(assessmentRepo).save(any());
		order.verify(caseRepo).finishReview(1L, DOCTOR, "PENDING_RE_REVIEW", "INCONCLUSIVE", "chetan03");
	}

	@Test
	void submitOnACaseLockedByAnotherDoctorIs409() {
		doThrow(new ConflictException("In review by Dr other.")).when(caseReviewService).lockCase(DOCTOR, 1L, TODAY);

		ConflictException e = assertThrows(ConflictException.class,
				() -> service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY));
		assertEquals("In review by Dr other.", e.getMessage());
		verify(assessmentRepo, never()).save(any());
		verify(caseRepo, never()).finishReview(anyLong(), anyInt(), anyString(), any(), anyString());
	}

	@Test
	void submitThatLostTheCaseMidwayIs409() {
		when(caseRepo.finishReview(eq(1L), eq(DOCTOR), anyString(), any(), anyString())).thenReturn(0);

		ConflictException e = assertThrows(ConflictException.class,
				() -> service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY));
		assertEquals(AssessmentService.CASE_CHANGED, e.getMessage());
	}

	@Test
	void aiInvalidXrayCaseIsReadByTheDoctor() {
		theCase.setXrayState(XrayState.INVALID);

		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "Clear lungs", NOTES,
				AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, null, null, null, null), TODAY);

		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertTrue(saved.getValue().getCxrAvailable());
		assertEquals("Clear lungs", saved.getValue().getCxrInterpretation());
	}

	private static List<CxrAnnotationRequest> arrowOn54() {
		AnnotationItem arrow = new AnnotationItem("a-1", "ArrowAnnotate", "Possible cavity",
				new ObjectMapper().createObjectNode().put("annotationUID", "u-1"));
		return List.of(new CxrAnnotationRequest(54L, null, null, List.of(arrow)));
	}

	private static AssessmentRequest draftWith(List<CxrAnnotationRequest> annotation) {
		return new AssessmentRequest(VISIT, null, true, "XRAY-ORDER-1", null, "half", null, null, null, null, annotation);
	}

	@Test
	void draftWithMarkingsSavesThemWithTheDraft() {
		List<CxrAnnotationRequest> markings = arrowOn54();

		service.saveDraft(DOCTOR, 1L, draftWith(markings), TODAY);

		ArgumentCaptor<ClinicalAssessment> draft = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(annotationService).saveWithDraft(eq(theCase), draft.capture(), eq(markings), eq(DOCTOR),
				eq("chetan saroya"), eq("chetan03"));
		assertEquals(55L, draft.getValue().getAssessmentID());
	}

	@Test
	void draftWithoutMarkingsKeepsWhatTheDraftHad() {
		service.saveDraft(DOCTOR, 1L, draftWith(null), TODAY);

		verify(annotationService, never()).saveWithDraft(any(), any(), any(), any(), any(), any());
	}

	@Test
	void markingsAreSavedEvenWithoutAnXray() {
		theCase.setXrayState(XrayState.NOT_DONE);
		AssessmentRequest request = draftWith(arrowOn54());

		service.saveDraft(DOCTOR, 1L, request, TODAY);

		verify(annotationService).saveWithDraft(eq(theCase), any(), eq(request.getCxrAnnotations()), eq(DOCTOR),
				any(), any());
	}

	@Test
	void submitHandsTheMarkingsOverToBeNumbered() {
		List<CxrAnnotationRequest> markings = arrowOn54();
		AssessmentRequest request = inconclusive(AssessmentAdvice.NAAT);
		request.setCxrAnnotations(markings);

		service.submit(DOCTOR, 1L, request, TODAY);

		ArgumentCaptor<ClinicalAssessment> submitted = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(annotationService).saveWithSubmit(eq(theCase), submitted.capture(), eq(markings), eq(DOCTOR),
				eq("chetan saroya"), eq("chetan03"));
		assertFalse(submitted.getValue().getIsDraft());
	}

	@Test
	void submitWithoutMarkingsStillNumbersTheDraftsMarkings() {
		service.submit(DOCTOR, 1L, inconclusive(AssessmentAdvice.NAAT), TODAY);

		verify(annotationService).saveWithSubmit(eq(theCase), any(), eq(null), eq(DOCTOR), any(), any());
	}

	@Test
	void noXrayCaseSavesTheXrayAnswersAsSent() {
		theCase.setXrayState(XrayState.NOT_DONE);

		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, null, "No obvious findings", NOTES,
				AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, null, null, null, null), TODAY);

		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertFalse(saved.getValue().getCxrAvailable(), "the case had no X-ray");
		assertTrue(saved.getValue().getCxrQualityAdequate());
		assertEquals("No obvious findings", saved.getValue().getCxrInterpretation());
	}

	@Test
	void inadequateCxrWithOtherFieldsFilledStillAsksForAnXray() {
		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, false, null, "opacity",
				NOTES, AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		assertEquals(CaseStatus.PENDING_RE_REVIEW, r.getStatus());
		assertEquals(List.of(RetestTestType.XRAY), r.getRetestRequests());
	}

	@Test
	void submitSavesTheXrayOrderAsSent() {
		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, " XRAY-ORDER-1 ",
				"Cavity right upper zone", NOTES, AssessmentOutcome.SUGGESTIVE_OF_TB, null, null, null, null), TODAY);

		assertEquals("XRAY-ORDER-1", r.getXrayExternalOrderID());
		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertEquals("XRAY-ORDER-1", saved.getValue().getXrayExternalOrderID());
	}

	@Test
	void submitSavesTheOutcomeOnTheXrayResultRead() {
		when(diagnosticResultRepo.findLatestXrayResultID("XRAY-ORDER-1", 947705813085L)).thenReturn(Optional.of(1386L));

		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, " XRAY-ORDER-1 ", "Cavity", NOTES,
				AssessmentOutcome.SUGGESTIVE_OF_TB, null, null, null, null), TODAY);

		verify(diagnosticResultRepo).saveClinicalAssessmentResult(1386L, "SUGGESTIVE_OF_TB", "chetan03");
	}

	@Test
	void outcomeIsNotSavedWhenTheOrderIsNotThisBeneficiarysXrayResult() {
		when(diagnosticResultRepo.findLatestXrayResultID("XRAY-ORDER-1", 947705813085L)).thenReturn(Optional.empty());

		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, "XRAY-ORDER-1", "Cavity", NOTES,
				AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		verify(diagnosticResultRepo, never()).saveClinicalAssessmentResult(any(), any(), any());
	}

	@Test
	void outcomeIsNotSavedWithoutAnXrayOrderOrAnOutcome() {
		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, null, "Clear", NOTES,
				AssessmentOutcome.NORMAL, null, null, null, null), TODAY);
		service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, false, "XRAY-ORDER-1", null, null, null,
				null, null, null, null), TODAY);

		verify(diagnosticResultRepo, never()).findLatestXrayResultID(any(), any());
		verify(diagnosticResultRepo, never()).saveClinicalAssessmentResult(any(), any(), any());
	}

	@Test
	void draftNeverSavesTheOutcomeOnTheXrayResult() {
		service.saveDraft(DOCTOR, 1L, new AssessmentRequest(VISIT, null, true, "XRAY-ORDER-1", null, null,
				AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		verify(diagnosticResultRepo, never()).saveClinicalAssessmentResult(any(), any(), any());
	}

	@Test
	void submitWithoutAnXrayOrderIsFine() {
		SubmitResponse r = service.submit(DOCTOR, 1L, new AssessmentRequest(VISIT, TODAY, true, null,
				"Clear lungs", NOTES, AssessmentOutcome.NORMAL, null, null, null, null), TODAY);

		assertEquals(CaseStatus.COMPLETED, r.getStatus());
		assertNull(r.getXrayExternalOrderID());
	}

	@Test
	void draftSavesTheXrayOrderAsSent() {
		service.saveDraft(DOCTOR, 1L, new AssessmentRequest(VISIT, null, true, " XRAY-ORDER-1 ", null, null, null,
				null, null, null, null), TODAY);

		ArgumentCaptor<ClinicalAssessment> saved = ArgumentCaptor.forClass(ClinicalAssessment.class);
		verify(assessmentRepo).save(saved.capture());
		assertEquals("XRAY-ORDER-1", saved.getValue().getXrayExternalOrderID());
	}
}
