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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.data.iemr.Annotation;
import com.iemr.tbmja.data.iemr.AnnotationVersion;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationItem;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionSummary;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationView;
import com.iemr.tbmja.dto.clinicalassessment.annotation.CxrAnnotationRequest;
import com.iemr.tbmja.dto.clinicalassessment.annotation.DicomReference;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.StoredDocument;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.AnnotationRepo;
import com.iemr.tbmja.repo.iemr.AnnotationVersionRepo;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;

/**
 * The doctor's markings on X-ray images (PRD 2 FR-40 to FR-42, FR-47). They are part of the assessment, one set per
 * image: Save Draft replaces the draft's sets, and Submit gives each set its image's next version number, after
 * which they never change (the assessment is read-only). The read APIs show only submitted versions.
 * <p>
 * Each marking keeps its author: a marking sent back unchanged (same id, tool, comment and shape as in the draft,
 * or else in the image's newest version) keeps its doctor and time; a new or changed marking gets the doctor
 * saving now.
 */
@Service
public class CxrAnnotationService {

	private static final Logger logger = LoggerFactory.getLogger(CxrAnnotationService.class);

	static final String IMAGE_NOT_FOUND = "X-ray image not found.";
	static final String IMAGE_NOT_OF_CASE = "cxrAnnotations.imageID is not an X-ray of this case's beneficiary.";
	static final String DUPLICATE_IMAGE = "Each X-ray image can be sent only once in cxrAnnotations.";
	static final String VERSION_NOT_FOUND = "This annotation version does not exist.";
	static final String SHAPE_NOT_OBJECT = "Each annotation shape must be a JSON object.";
	static final String SHAPE_TOO_LARGE = "An annotation shape can be at most 64 KB.";

	/** Documents that are X-ray images: the X-ray itself and the device's annotated copy. */
	static final Set<String> XRAY_IMAGE_TYPES = Set.of("XRAY_CHEST", "XRAY_CHEST_ANNOTATED");
	/** Largest shape accepted, in characters of its JSON text. */
	static final int MAX_SHAPE_LENGTH = 64 * 1024;

	private final CaseAccessService caseAccessService;
	private final CaseDocumentService caseDocumentService;
	private final AnnotationVersionRepo versionRepo;
	private final AnnotationRepo annotationRepo;
	private final ClinicalAssessmentRepo assessmentRepo;
	private final CaseEvidenceRepo clock;
	private final ObjectMapper objectMapper;

	public CxrAnnotationService(CaseAccessService caseAccessService, CaseDocumentService caseDocumentService,
			AnnotationVersionRepo versionRepo, AnnotationRepo annotationRepo, ClinicalAssessmentRepo assessmentRepo,
			CaseEvidenceRepo clock, ObjectMapper objectMapper) {
		this.caseAccessService = caseAccessService;
		this.caseDocumentService = caseDocumentService;
		this.versionRepo = versionRepo;
		this.annotationRepo = annotationRepo;
		this.assessmentRepo = assessmentRepo;
		this.clock = clock;
		this.objectMapper = objectMapper;
	}

	// ---- Saving: called by AssessmentService inside its draft / submit transaction ----

	/**
	 * Save Draft: the draft's markings become the ones sent (one item per image; an image not sent, or sent with an
	 * empty list, has no markings any more). The caller has already checked the review and that the case has an X-ray.
	 */
	public void saveWithDraft(ClinicalAssessmentCase c, ClinicalAssessment draft, List<CxrAnnotationRequest> requests,
			Integer userID, String doctorName, String by) {
		replaceAll(c, draft, requests, userID, doctorName, by);
	}

	/**
	 * Submit: when markings are sent they replace the draft's; then each image's set gets that image's next version
	 * number. From then on they never change.
	 */
	public void saveWithSubmit(ClinicalAssessmentCase c, ClinicalAssessment submitted,
			List<CxrAnnotationRequest> requests, Integer userID, String doctorName, String by) {
		// 1. Markings sent with the submit replace the draft's.
		if (requests != null) {
			replaceAll(c, submitted, requests, userID, doctorName, by);
		}

		// 2. Give each image's set the image's next version number. Images are taken in ID order and each image's
		// sets are locked, so two submits at the same moment never share a number (nor wait on each other in a loop).
		LocalDateTime now = clock.databaseNow();
		for (AnnotationVersion set :
				versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(submitted.getAssessmentID())) {
			int highestVersionNo = versionRepo.lockHighestVersionNo(set.getDocumentID());
			set.setVersionNo(highestVersionNo + 1);
			set.setDoctorUserID(userID);
			set.setDoctorName(doctorName);
			set.setLastSavedAt(now);
			set.setModifiedBy(by);
			versionRepo.save(set);
			logger.info("Annotations submitted: imageID={}, version {}, assessmentID={}", set.getDocumentID(),
					set.getVersionNo(), submitted.getAssessmentID());
		}
	}

	/** The markings saved with an assessment, one item per image, for the assessment views; empty when none. */
	/**
	 * The sets of several assessments of the case, by assessment ID, read with two queries in all (the sets, then
	 * their markings) instead of one per assessment and one per set. An assessment without sets is left out.
	 */
	public Map<Long, List<AnnotationVersionResponse>> ofAssessments(Long caseID, Collection<Long> assessmentIDs) {
		Map<Long, List<AnnotationVersionResponse>> result = new HashMap<>();
		if (assessmentIDs.isEmpty()) {
			return result;
		}
		List<AnnotationVersion> sets =
				versionRepo.findByAssessmentIDInAndDeletedFalseOrderByAssessmentIDAscDocumentIDAsc(assessmentIDs);
		if (sets.isEmpty()) {
			return result;
		}
		List<Long> setIDs = new ArrayList<>();
		for (AnnotationVersion set : sets) {
			setIDs.add(set.getAnnotationVersionID());
		}
		Map<Long, List<Annotation>> markingsBySet = new HashMap<>();
		for (Annotation a : annotationRepo.findByAnnotationVersionIDInOrderByAnnotationVersionIDAscSortOrderAsc(setIDs)) {
			markingsBySet.computeIfAbsent(a.getAnnotationVersionID(), k -> new ArrayList<>()).add(a);
		}
		for (AnnotationVersion set : sets) {
			result.computeIfAbsent(set.getAssessmentID(), k -> new ArrayList<>()).add(
					toResponse(caseID, set, markingsBySet.getOrDefault(set.getAnnotationVersionID(), List.of())));
		}
		return result;
	}

	public List<AnnotationVersionResponse> ofAssessment(Long caseID, Long assessmentID) {
		List<AnnotationVersionResponse> result = new ArrayList<>();
		for (AnnotationVersion set : versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(assessmentID)) {
			result.add(toResponse(caseID, set));
		}
		return result;
	}

	// ---- Reading: the X-ray viewer's APIs, submitted versions only ----

	/** The image's newest submitted version; {@code versionNo} null and no markings when there is none yet. */
	public AnnotationVersionResponse latest(Integer userID, Long caseID, Long imageID) {
		ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
		xrayImage(c, imageID);
		Optional<AnnotationVersion> newest =
				versionRepo.findFirstByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(imageID);
		if (newest.isEmpty()) {
			return new AnnotationVersionResponse(caseID, imageID, null, null, null, null, null, List.of());
		}
		return toResponse(caseID, newest.get());
	}

	/** The image's submitted versions, newest first. */
	public List<AnnotationVersionSummary> versions(Integer userID, Long caseID, Long imageID) {
		ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
		xrayImage(c, imageID);
		List<AnnotationVersion> versions =
				versionRepo.findByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(imageID);
		// The visit numbers of all the versions' assessments in one query.
		Set<Long> assessmentIDs = new HashSet<>();
		for (AnnotationVersion v : versions) {
			assessmentIDs.add(v.getAssessmentID());
		}
		Map<Long, Integer> visitNoByAssessment = new HashMap<>();
		if (!assessmentIDs.isEmpty()) {
			for (ClinicalAssessment a : assessmentRepo.findAllById(assessmentIDs)) {
				visitNoByAssessment.put(a.getAssessmentID(), a.getVisitNo());
			}
		}
		List<AnnotationVersionSummary> result = new ArrayList<>();
		for (AnnotationVersion v : versions) {
			Integer visitNo = visitNoByAssessment.get(v.getAssessmentID());
			result.add(new AnnotationVersionSummary(v.getVersionNo(), v.getAssessmentID(), v.getCaseID(), visitNo,
					v.getDoctorName(), v.getLastSavedAt(), v.getNote(), v.getAnnotationCount()));
		}
		return result;
	}

	/** One submitted version of the image with its markings; 404 when it does not exist. */
	public AnnotationVersionResponse version(Integer userID, Long caseID, Long imageID, Integer versionNo) {
		ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
		xrayImage(c, imageID);
		AnnotationVersion v = versionRepo.findByDocumentIDAndVersionNoAndDeletedFalse(imageID, versionNo)
				.orElseThrow(() -> new NotFoundException(VERSION_NOT_FOUND));
		return toResponse(caseID, v);
	}

	// ---- Helpers ----

	/**
	 * Makes the assessment's markings exactly the ones sent: each image at most once; the sets of images not sent
	 * are removed; each image sent gets its markings replaced.
	 */
	private void replaceAll(ClinicalAssessmentCase c, ClinicalAssessment assessment,
			List<CxrAnnotationRequest> requests, Integer userID, String doctorName, String by) {
		// 1. Each image only once.
		Set<Long> sentImages = new HashSet<>();
		for (CxrAnnotationRequest request : requests) {
			if (!sentImages.add(request.getImageID())) {
				throw new BadRequestException(DUPLICATE_IMAGE);
			}
		}

		// 2. Images that had markings but are not sent any more lose them.
		for (AnnotationVersion set :
				versionRepo.findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(assessment.getAssessmentID())) {
			if (!sentImages.contains(set.getDocumentID())) {
				annotationRepo.deleteByVersion(set.getAnnotationVersionID());
				versionRepo.delete(set);
				logger.info("Annotations removed: imageID={}, assessmentID={}", set.getDocumentID(),
						assessment.getAssessmentID());
			}
		}

		// 3. Each image sent: its markings become the ones sent.
		for (CxrAnnotationRequest request : requests) {
			replaceMarkings(c, assessment, request, userID, doctorName, by);
		}
	}

	/**
	 * Replaces the markings of one image of the assessment with the ones sent (an empty list removes them), keeping
	 * each unchanged marking's author.
	 */
	private void replaceMarkings(ClinicalAssessmentCase c, ClinicalAssessment assessment,
			CxrAnnotationRequest request, Integer userID, String doctorName, String by) {
		// 1. The image must be an X-ray of the case's person; each shape a JSON object of at most 64 KB.
		Optional<StoredDocument> document = caseDocumentService.documentOf(c, request.getImageID());
		boolean isXray = document.isPresent() && XRAY_IMAGE_TYPES.contains(document.get().getDocumentType());
		if (!isXray) {
			throw new BadRequestException(IMAGE_NOT_OF_CASE);
		}
		StoredDocument image = document.get();
		List<String> shapes = new ArrayList<>();
		for (AnnotationItem item : request.getAnnotations()) {
			shapes.add(shapeText(item.getShape()));
		}

		// 2. The markings so far, to keep the authors of unchanged ones: the image's newest version, then the
		// draft's (the draft wins when both have the same id). Then the draft's markings are removed.
		Map<String, Annotation> earlierByID = new HashMap<>();
		Optional<AnnotationVersion> newestVersion =
				versionRepo.findFirstByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(
						image.getDocumentID());
		if (newestVersion.isPresent()) {
			addByID(earlierByID, markings(newestVersion.get()));
		}
		Optional<AnnotationVersion> current = versionRepo.findByAssessmentIDAndDocumentIDAndDeletedFalse(
				assessment.getAssessmentID(), image.getDocumentID());
		if (current.isPresent()) {
			addByID(earlierByID, markings(current.get()));
			annotationRepo.deleteByVersion(current.get().getAnnotationVersionID());
		}

		// 3. No markings sent: the image has none on this assessment.
		if (request.getAnnotations().isEmpty()) {
			if (current.isPresent()) {
				versionRepo.delete(current.get());
				logger.info("Annotations removed: imageID={}, assessmentID={}", image.getDocumentID(),
						assessment.getAssessmentID());
			}
			return;
		}

		// 4. Save the set, then its markings in the order sent.
		LocalDateTime now = clock.databaseNow();
		AnnotationVersion set = current.orElseGet(() -> newSet(c, assessment, by));
		DicomReference dicom = request.getDicom();
		set.setDocumentID(image.getDocumentID());
		set.setBeneficiaryID(image.getBeneficiaryID());
		set.setStudyInstanceUID(dicom == null ? null : trimToNull(dicom.getStudyInstanceUID()));
		set.setSopInstanceUID(dicom == null ? null : trimToNull(dicom.getSopInstanceUID()));
		set.setNote(trimToNull(request.getNote()));
		set.setAnnotationCount(request.getAnnotations().size());
		set.setDoctorUserID(userID);
		set.setDoctorName(doctorName);
		set.setLastSavedAt(now);
		set.setModifiedBy(by);
		set = versionRepo.save(set);

		for (int i = 0; i < request.getAnnotations().size(); i++) {
			AnnotationItem item = request.getAnnotations().get(i);
			Annotation marking = newMarking(set.getAnnotationVersionID(), i, item, shapes.get(i));
			Annotation earlier = earlierByID.get(marking.getClientAnnotationID());
			if (earlier != null && sameMarking(earlier, item)) {
				marking.setAuthorUserID(earlier.getAuthorUserID());
				marking.setAuthorName(earlier.getAuthorName());
				marking.setUpdatedAt(earlier.getUpdatedAt());
			} else {
				marking.setAuthorUserID(userID);
				marking.setAuthorName(doctorName);
				marking.setUpdatedAt(now);
			}
			annotationRepo.save(marking);
		}
		logger.info("Annotations saved: imageID={}, {} markings, assessmentID={}, userID={}", image.getDocumentID(),
				set.getAnnotationCount(), assessment.getAssessmentID(), userID);
	}

	/** The image, when it is an X-ray of the case's beneficiary; 404 otherwise. */
	private StoredDocument xrayImage(ClinicalAssessmentCase c, Long imageID) {
		Optional<StoredDocument> document = caseDocumentService.documentOf(c, imageID);
		boolean isXray = document.isPresent() && XRAY_IMAGE_TYPES.contains(document.get().getDocumentType());
		if (!isXray) {
			throw new NotFoundException(IMAGE_NOT_FOUND);
		}
		return document.get();
	}

	/** The shape as JSON text; 400 when it is not a JSON object or is larger than 64 KB. */
	private String shapeText(JsonNode shape) {
		if (shape == null || !shape.isObject()) {
			throw new BadRequestException(SHAPE_NOT_OBJECT);
		}
		String text = shape.toString();
		if (text.length() > MAX_SHAPE_LENGTH) {
			throw new BadRequestException(SHAPE_TOO_LARGE);
		}
		return text;
	}

	/** True when the sent marking has the saved marking's id, tool, comment and shape. */
	private boolean sameMarking(Annotation saved, AnnotationItem sent) {
		return Objects.equals(saved.getClientAnnotationID(), sent.getId().trim())
				&& Objects.equals(saved.getTool(), sent.getTool().trim())
				&& Objects.equals(saved.getComment(), trimToNull(sent.getComment()))
				&& Objects.equals(readShape(saved.getShape()), sent.getShape());
	}

	private static void addByID(Map<String, Annotation> byID, List<Annotation> markings) {
		for (Annotation marking : markings) {
			byID.put(marking.getClientAnnotationID(), marking);
		}
	}

	private static AnnotationVersion newSet(ClinicalAssessmentCase c, ClinicalAssessment assessment, String by) {
		AnnotationVersion set = new AnnotationVersion();
		set.setAssessmentID(assessment.getAssessmentID());
		set.setCaseID(c.getCaseID());
		set.setCreatedBy(by);
		return set;
	}

	private static Annotation newMarking(Long setID, int sortOrder, AnnotationItem item, String shape) {
		Annotation a = new Annotation();
		a.setAnnotationVersionID(setID);
		a.setSortOrder(sortOrder);
		a.setClientAnnotationID(item.getId().trim());
		a.setTool(item.getTool().trim());
		a.setComment(trimToNull(item.getComment()));
		a.setShape(shape);
		return a;
	}

	private AnnotationVersionResponse toResponse(Long caseID, AnnotationVersion v) {
		return toResponse(caseID, v, markings(v));
	}

	private AnnotationVersionResponse toResponse(Long caseID, AnnotationVersion v, List<Annotation> markings) {
		DicomReference dicom = null;
		if (v.getStudyInstanceUID() != null || v.getSopInstanceUID() != null) {
			dicom = new DicomReference(v.getStudyInstanceUID(), v.getSopInstanceUID());
		}
		List<AnnotationView> annotations = new ArrayList<>();
		for (Annotation a : markings) {
			annotations.add(new AnnotationView(a.getClientAnnotationID(), a.getTool(), a.getComment(),
					a.getAuthorUserID(), a.getAuthorName(), a.getUpdatedAt(), readShape(a.getShape())));
		}
		return new AnnotationVersionResponse(caseID, v.getDocumentID(), v.getVersionNo(), v.getLastSavedAt(),
				v.getDoctorName(), v.getNote(), dicom, annotations);
	}

	/** The markings of a set, in the order they were sent. */
	private List<Annotation> markings(AnnotationVersion v) {
		return annotationRepo.findByAnnotationVersionIDOrderBySortOrderAsc(v.getAnnotationVersionID());
	}

	private JsonNode readShape(String shape) {
		try {
			return objectMapper.readTree(shape);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("Stored annotation shape is not valid JSON", e);
		}
	}

	private static String trimToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}
}
