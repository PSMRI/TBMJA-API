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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.iemr.Annotation;
import com.iemr.tbmja.data.iemr.AnnotationVersion;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationItem;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionSummary;
import com.iemr.tbmja.dto.clinicalassessment.annotation.CxrAnnotationRequest;
import com.iemr.tbmja.dto.clinicalassessment.annotation.DicomReference;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.StoredDocument;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.AnnotationRepo;
import com.iemr.tbmja.repo.iemr.AnnotationVersionRepo;
import com.iemr.tbmja.repo.iemr.BeneficiaryDetailsRepo;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;

class CxrAnnotationServiceTest {

	private static final int DOCTOR = 2541;
	private static final String NAME = "Asha Sharma";
	private static final String LOGIN = "drsharma";
	private static final long AMRIT_ID = 827963652052L;
	private static final long CASE = 1L;
	private static final long IMAGE = 54L;
	private static final long SECOND_IMAGE = 61L;
	private static final long ASSESSMENT = 55L;
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 15, 0);
	private static final ObjectMapper JSON = new ObjectMapper();

	private BeneficiaryDetailsRepo detailsRepo;
	private AnnotationVersionRepo versionRepo;
	private AnnotationRepo annotationRepo;
	private ClinicalAssessmentRepo assessmentRepo;
	private ClinicalAssessmentCase theCase;
	private ClinicalAssessment assessment;
	private CxrAnnotationService service;

	@BeforeEach
	void setUp() {
		DoctorAccessService access = mock(DoctorAccessService.class);
		ClinicalAssessmentCaseRepo caseRepo = mock(ClinicalAssessmentCaseRepo.class);
		detailsRepo = mock(BeneficiaryDetailsRepo.class);
		versionRepo = mock(AnnotationVersionRepo.class);
		annotationRepo = mock(AnnotationRepo.class);
		assessmentRepo = mock(ClinicalAssessmentRepo.class);
		CaseEvidenceRepo clock = mock(CaseEvidenceRepo.class);
		CaseAccessService caseAccess = new CaseAccessService(access, caseRepo);
		CaseDocumentService documents = new CaseDocumentService(caseAccess, detailsRepo,
				mock(DocumentLinkSigner.class));
		service = new CxrAnnotationService(caseAccess, documents, versionRepo, annotationRepo, assessmentRepo, clock,
				JSON);

		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409));
		theCase = new ClinicalAssessmentCase();
		theCase.setCaseID(CASE);
		theCase.setBenRegID(35130L);
		theCase.setBeneficiaryID(AMRIT_ID);
		theCase.setVanID(409);
		theCase.setStatus(CaseStatus.IN_REVIEW);
		when(caseRepo.findById(CASE)).thenReturn(Optional.of(theCase));
		assessment = new ClinicalAssessment();
		assessment.setAssessmentID(ASSESSMENT);
		assessment.setCaseID(CASE);
		when(detailsRepo.findDocument(IMAGE)).thenReturn(Optional.of(image("XRAY_CHEST", AMRIT_ID)));
		when(clock.databaseNow()).thenReturn(NOW);
		when(detailsRepo.findDocument(SECOND_IMAGE)).thenReturn(Optional.of(new StoredDocument(SECOND_IMAGE, AMRIT_ID,
				"XRAY_CHEST", "image/png", "61.png", "docs/61.png")));
		when(versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(ASSESSMENT)).thenReturn(List.of());
		when(versionRepo.findByAssessmentIDAndDocumentIDAndDeletedFalse(eq(ASSESSMENT), any()))
				.thenReturn(Optional.empty());
		when(versionRepo.save(any())).thenAnswer(call -> {
			AnnotationVersion v = call.getArgument(0);
			if (v.getAnnotationVersionID() == null) {
				v.setAnnotationVersionID(900L);
			}
			return v;
		});
	}

	private static StoredDocument image(String type, Long owner) {
		return new StoredDocument(IMAGE, owner, type, "application/dicom", "54.dcm", "docs/54.dcm");
	}

	private static JsonNode shape(String json) throws Exception {
		return JSON.readTree(json);
	}

	private static AnnotationItem arrow() throws Exception {
		return new AnnotationItem("a-1", "ArrowAnnotate", "Possible cavity",
				shape("{\"annotationUID\":\"u-1\",\"data\":{\"handles\":{\"points\":[[220.0,130.5,0]]}}}"));
	}

	/** The request's list with one image (IMAGE) and these markings on it. */
	private static List<CxrAnnotationRequest> markings(AnnotationItem... items) {
		return List.of(markingsOn(IMAGE, items));
	}

	private static CxrAnnotationRequest markingsOn(long imageID, AnnotationItem... items) {
		return new CxrAnnotationRequest(imageID, new DicomReference("1.2.3", "1.2.3.4"), null, List.of(items));
	}

	/** The draft has these sets: listed for the assessment, and found by image. */
	private void draftHas(AnnotationVersion... sets) {
		when(versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(ASSESSMENT)).thenReturn(List.of(sets));
		for (AnnotationVersion set : sets) {
			when(versionRepo.findByAssessmentIDAndDocumentIDAndDeletedFalse(ASSESSMENT, set.getDocumentID()))
					.thenReturn(Optional.of(set));
		}
	}

	/** A saved set (id 800) with one marking by Dr Verma, as the repos return it. */
	private AnnotationVersion savedSet(Integer versionNo, AnnotationItem item) {
		AnnotationVersion v = new AnnotationVersion();
		v.setAnnotationVersionID(800L);
		v.setAssessmentID(ASSESSMENT);
		v.setCaseID(CASE);
		v.setDocumentID(IMAGE);
		v.setVersionNo(versionNo);
		v.setStudyInstanceUID("1.2.3");
		v.setSopInstanceUID("1.2.3.4");
		v.setAnnotationCount(1);
		v.setDoctorName("Ravi Verma");
		v.setLastSavedAt(NOW.minusDays(1));
		Annotation a = new Annotation();
		a.setClientAnnotationID(item.getId());
		a.setTool(item.getTool());
		a.setComment(item.getComment());
		a.setShape(item.getShape().toString());
		a.setAuthorUserID(2600);
		a.setAuthorName("Ravi Verma");
		a.setUpdatedAt(NOW.minusDays(1));
		when(annotationRepo.findByAnnotationVersionIDOrderBySortOrderAsc(800L)).thenReturn(List.of(a));
		return v;
	}

	@Test
	void firstDraftSaveCreatesTheSetWithoutAVersionNumber() throws Exception {
		service.saveWithDraft(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN);

		ArgumentCaptor<AnnotationVersion> set = ArgumentCaptor.forClass(AnnotationVersion.class);
		verify(versionRepo).save(set.capture());
		assertEquals(ASSESSMENT, set.getValue().getAssessmentID());
		assertEquals(IMAGE, set.getValue().getDocumentID());
		assertEquals(AMRIT_ID, set.getValue().getBeneficiaryID());
		assertNull(set.getValue().getVersionNo(), "no number while the assessment is a draft");
		assertEquals(NOW, set.getValue().getLastSavedAt());
		ArgumentCaptor<Annotation> marking = ArgumentCaptor.forClass(Annotation.class);
		verify(annotationRepo).save(marking.capture());
		assertEquals(900L, marking.getValue().getAnnotationVersionID());
		assertEquals(arrow().getShape(), JSON.readTree(marking.getValue().getShape()), "shape stored as sent");
		assertEquals(DOCTOR, marking.getValue().getAuthorUserID());
		assertEquals(NOW, marking.getValue().getUpdatedAt());
	}

	@Test
	void nextDraftSaveReplacesTheDraftsMarkings() throws Exception {
		AnnotationVersion draftSet = savedSet(null, arrow());
		draftHas(draftSet);
		AnnotationItem rectangle = new AnnotationItem("a-2", "RectangleROI", null, shape("{\"annotationUID\":\"u-2\"}"));

		service.saveWithDraft(theCase, assessment, markings(arrow(), rectangle), DOCTOR, NAME, LOGIN);

		verify(annotationRepo).deleteByVersion(800L);
		ArgumentCaptor<Annotation> saved = ArgumentCaptor.forClass(Annotation.class);
		verify(annotationRepo, times(2)).save(saved.capture());
		Annotation kept = saved.getAllValues().get(0);
		assertEquals(2600, kept.getAuthorUserID(), "unchanged arrow keeps Dr Verma");
		assertEquals(NOW.minusDays(1), kept.getUpdatedAt());
		Annotation added = saved.getAllValues().get(1);
		assertEquals(DOCTOR, added.getAuthorUserID(), "new rectangle is the saving doctor's");
		assertEquals(2, draftSet.getAnnotationCount());
	}

	@Test
	void changedMarkingGetsTheSavingDoctor() throws Exception {
		AnnotationVersion draftSet = savedSet(null, arrow());
		draftHas(draftSet);
		AnnotationItem moved = arrow();
		moved.setComment("Cavity, 2 cm");

		service.saveWithDraft(theCase, assessment, markings(moved), DOCTOR, NAME, LOGIN);

		ArgumentCaptor<Annotation> saved = ArgumentCaptor.forClass(Annotation.class);
		verify(annotationRepo).save(saved.capture());
		assertEquals(DOCTOR, saved.getValue().getAuthorUserID());
		assertEquals(NAME, saved.getValue().getAuthorName());
	}

	@Test
	void markingFromTheImagesLastVersionKeepsItsAuthorInANewDraft() throws Exception {
		AnnotationVersion lastVersion = savedSet(3, arrow());
		when(versionRepo.findFirstByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(IMAGE))
				.thenReturn(Optional.of(lastVersion));

		service.saveWithDraft(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN);

		ArgumentCaptor<Annotation> saved = ArgumentCaptor.forClass(Annotation.class);
		verify(annotationRepo).save(saved.capture());
		assertEquals(2600, saved.getValue().getAuthorUserID());
	}

	@Test
	void emptyMarkingsOfAnImageRemoveThatImagesSet() throws Exception {
		AnnotationVersion draftSet = savedSet(null, arrow());
		draftHas(draftSet);

		service.saveWithDraft(theCase, assessment, markings(), DOCTOR, NAME, LOGIN);

		verify(annotationRepo).deleteByVersion(800L);
		verify(versionRepo).delete(draftSet);
		verify(annotationRepo, never()).save(any());
	}

	@Test
	void emptyListRemovesAllTheDraftsMarkings() throws Exception {
		AnnotationVersion draftSet = savedSet(null, arrow());
		draftHas(draftSet);

		service.saveWithDraft(theCase, assessment, List.of(), DOCTOR, NAME, LOGIN);

		verify(annotationRepo).deleteByVersion(800L);
		verify(versionRepo).delete(draftSet);
		verify(versionRepo, never()).save(any());
	}

	@Test
	void eachImageGetsItsOwnSet() throws Exception {
		service.saveWithDraft(theCase, assessment, List.of(markingsOn(IMAGE, arrow()), markingsOn(SECOND_IMAGE,
				arrow())), DOCTOR, NAME, LOGIN);

		ArgumentCaptor<AnnotationVersion> sets = ArgumentCaptor.forClass(AnnotationVersion.class);
		verify(versionRepo, times(2)).save(sets.capture());
		assertEquals(IMAGE, sets.getAllValues().get(0).getDocumentID());
		assertEquals(SECOND_IMAGE, sets.getAllValues().get(1).getDocumentID());
		verify(annotationRepo, times(2)).save(any());
	}

	@Test
	void imageLeftOutOfTheListLosesItsMarkings() throws Exception {
		AnnotationVersion firstImage = savedSet(null, arrow());
		AnnotationVersion secondImage = new AnnotationVersion();
		secondImage.setAnnotationVersionID(801L);
		secondImage.setAssessmentID(ASSESSMENT);
		secondImage.setDocumentID(SECOND_IMAGE);
		draftHas(firstImage, secondImage);

		service.saveWithDraft(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN);

		verify(annotationRepo).deleteByVersion(801L);
		verify(versionRepo).delete(secondImage);
		verify(versionRepo, never()).delete(firstImage);
		verify(versionRepo).save(firstImage);
	}

	@Test
	void sameImageTwiceIs400() throws Exception {
		List<CxrAnnotationRequest> twice = List.of(markingsOn(IMAGE, arrow()), markingsOn(IMAGE));

		assertEquals(CxrAnnotationService.DUPLICATE_IMAGE, assertThrows(BadRequestException.class,
				() -> service.saveWithDraft(theCase, assessment, twice, DOCTOR, NAME, LOGIN)).getMessage());
		verify(versionRepo, never()).save(any());
		verify(versionRepo, never()).delete(any());
	}

	@Test
	void imageOfAnotherPersonOrNotAnXrayIs400() throws Exception {
		when(detailsRepo.findDocument(IMAGE)).thenReturn(Optional.of(image("XRAY_CHEST", 1L)));
		assertEquals(CxrAnnotationService.IMAGE_NOT_OF_CASE, assertThrows(BadRequestException.class,
				() -> service.saveWithDraft(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN))
				.getMessage());

		when(detailsRepo.findDocument(IMAGE)).thenReturn(Optional.of(image("CAD", AMRIT_ID)));
		assertThrows(BadRequestException.class,
				() -> service.saveWithDraft(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN));
		verify(versionRepo, never()).save(any());
	}

	@Test
	void shapeMustBeAJsonObject() throws Exception {
		AnnotationItem bad = new AnnotationItem("a-1", "Length", null, shape("[1, 2]"));

		assertEquals(CxrAnnotationService.SHAPE_NOT_OBJECT, assertThrows(BadRequestException.class,
				() -> service.saveWithDraft(theCase, assessment, markings(bad), DOCTOR, NAME, LOGIN)).getMessage());
	}

	@Test
	void submitNumbersTheDraftsMarkings() throws Exception {
		AnnotationVersion draftSet = savedSet(null, arrow());
		draftHas(draftSet);
		when(versionRepo.lockHighestVersionNo(IMAGE)).thenReturn(2);

		service.saveWithSubmit(theCase, assessment, null, DOCTOR, NAME, LOGIN);

		assertEquals(3, draftSet.getVersionNo());
		assertEquals(NAME, draftSet.getDoctorName(), "the submitting doctor");
		assertEquals(NOW, draftSet.getLastSavedAt());
		verify(versionRepo).save(draftSet);
		verify(annotationRepo, never()).deleteByVersion(any());
	}

	@Test
	void submitWithMarkingsSavesThemThenNumbersThem() throws Exception {
		AnnotationVersion afterSave = savedSet(null, arrow());
		when(versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(ASSESSMENT)).thenReturn(List.of(),
				List.of(afterSave));
		when(versionRepo.lockHighestVersionNo(IMAGE)).thenReturn(0);

		service.saveWithSubmit(theCase, assessment, markings(arrow()), DOCTOR, NAME, LOGIN);

		verify(annotationRepo).save(any());
		ArgumentCaptor<AnnotationVersion> sets = ArgumentCaptor.forClass(AnnotationVersion.class);
		verify(versionRepo, times(2)).save(sets.capture());
		assertEquals(1, sets.getAllValues().get(1).getVersionNo());
	}

	@Test
	void submitNumbersEachImageSeparately() throws Exception {
		AnnotationVersion firstImage = savedSet(null, arrow());
		AnnotationVersion secondImage = new AnnotationVersion();
		secondImage.setAnnotationVersionID(801L);
		secondImage.setAssessmentID(ASSESSMENT);
		secondImage.setDocumentID(SECOND_IMAGE);
		draftHas(firstImage, secondImage);
		when(versionRepo.lockHighestVersionNo(IMAGE)).thenReturn(4);
		when(versionRepo.lockHighestVersionNo(SECOND_IMAGE)).thenReturn(0);

		service.saveWithSubmit(theCase, assessment, null, DOCTOR, NAME, LOGIN);

		assertEquals(5, firstImage.getVersionNo());
		assertEquals(1, secondImage.getVersionNo(), "the other image's own first version");
	}

	@Test
	void submitWithoutAnyMarkingsCreatesNoVersion() {
		service.saveWithSubmit(theCase, assessment, null, DOCTOR, NAME, LOGIN);

		verify(versionRepo, never()).lockHighestVersionNo(any());
		verify(versionRepo, never()).save(any());
	}

	@Test
	void severalAssessmentsReadTheirMarkingsInTwoQueries() throws Exception {
		assertTrue(service.ofAssessments(CASE, List.of()).isEmpty());

		AnnotationVersion submitted = savedSet(2, arrow());
		Annotation marking = annotationRepo.findByAnnotationVersionIDOrderBySortOrderAsc(800L).get(0);
		marking.setAnnotationVersionID(800L);
		when(versionRepo.findByAssessmentIDInAndDeletedFalseOrderByAssessmentIDAscDocumentIDAsc(List.of(ASSESSMENT, 56L)))
				.thenReturn(List.of(submitted));
		when(annotationRepo.findByAnnotationVersionIDInOrderByAnnotationVersionIDAscSortOrderAsc(List.of(800L)))
				.thenReturn(List.of(marking));

		Map<Long, List<AnnotationVersionResponse>> byAssessment = service.ofAssessments(CASE, List.of(ASSESSMENT, 56L));
		assertEquals(1, byAssessment.size(), "an assessment without markings is left out");
		AnnotationVersionResponse r = byAssessment.get(ASSESSMENT).get(0);
		assertEquals(2, r.getVersionNo());
		assertEquals(IMAGE, r.getImageID());
		assertEquals("Ravi Verma", r.getAnnotations().get(0).getAuthor());
		// Once by this test to get the marking above; never by the batch read.
		verify(annotationRepo, times(1)).findByAnnotationVersionIDOrderBySortOrderAsc(800L);
	}

	@Test
	void assessmentViewShowsItsMarkingsPerImage() throws Exception {
		assertTrue(service.ofAssessment(CASE, ASSESSMENT).isEmpty());

		AnnotationVersion submitted = savedSet(2, arrow());
		draftHas(submitted);
		List<AnnotationVersionResponse> all = service.ofAssessment(CASE, ASSESSMENT);
		assertEquals(1, all.size());
		AnnotationVersionResponse r = all.get(0);
		assertEquals(2, r.getVersionNo());
		assertEquals(IMAGE, r.getImageID());
		assertEquals("Ravi Verma", r.getAnnotations().get(0).getAuthor());
	}

	@Test
	void readAPIsShowSubmittedVersionsOnly() throws Exception {
		AnnotationVersionResponse none = service.latest(DOCTOR, CASE, IMAGE);
		assertNull(none.getVersionNo());
		assertTrue(none.getAnnotations().isEmpty());

		AnnotationVersion v = savedSet(2, arrow());
		ClinicalAssessment visit = new ClinicalAssessment();
		visit.setAssessmentID(ASSESSMENT);
		visit.setVisitNo(1);
		when(assessmentRepo.findAllById(Set.of(ASSESSMENT))).thenReturn(List.of(visit));
		when(versionRepo.findByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(IMAGE))
				.thenReturn(List.of(v));
		when(versionRepo.findByDocumentIDAndVersionNoAndDeletedFalse(IMAGE, 2)).thenReturn(Optional.of(v));

		List<AnnotationVersionSummary> history = service.versions(DOCTOR, CASE, IMAGE);
		assertEquals(2, history.get(0).getVersionNo());
		assertEquals(ASSESSMENT, history.get(0).getAssessmentID());
		assertEquals(1, history.get(0).getVisitNo());

		assertEquals("Possible cavity", service.version(DOCTOR, CASE, IMAGE, 2).getAnnotations().get(0).getComment());
		assertEquals(CxrAnnotationService.VERSION_NOT_FOUND,
				assertThrows(NotFoundException.class, () -> service.version(DOCTOR, CASE, IMAGE, 7)).getMessage());

		when(detailsRepo.findDocument(IMAGE)).thenReturn(Optional.of(image("CAD", AMRIT_ID)));
		assertEquals(CxrAnnotationService.IMAGE_NOT_FOUND,
				assertThrows(NotFoundException.class, () -> service.latest(DOCTOR, CASE, IMAGE)).getMessage());
	}
}
