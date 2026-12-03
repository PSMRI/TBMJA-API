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

import static com.iemr.tbmja.data.enums.AssessmentAdvice.NAAT;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.OTHER_INVESTIGATIONS;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.REFER_HIGHER_CENTRE;
import static com.iemr.tbmja.data.enums.AssessmentAdvice.REPEAT_CXR;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.annotation.CxrAnnotationRequest;
import com.iemr.tbmja.dto.clinicalassessment.CaseDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.SubmitResponse;
import com.iemr.tbmja.dto.clinicalassessment.XrayOrderRow;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.AssessmentRules;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

/**
 * Draft save and submit of the assessment form. Both need the caller to hold the
 * case's review (Review button) and restart its time-out. Submit saves the assessment as the next visit, moves the
 * case on, sends retest requests to the camp and ends the review, all in one transaction.
 */
@Service
public class AssessmentService {

    private static final Logger logger = LoggerFactory.getLogger(AssessmentService.class);

    static final String NOT_HOLDING = "You are not reviewing this case now. Please click Review first.";
    static final String ANNOTATIONS_NEED_XRAY = "Annotations can be saved only when the case has an X-ray.";
    static final String VISIT_NOT_OF_CASE = "visitCode is not a visit of this case's beneficiary.";
    private static final Set<RetestStatus> OPEN = Set.of(RetestStatus.REQUESTED, RetestStatus.ORDERED);
    /** DownSynced value of a draft: the camp down-sync never picks it, so drafts stay on central. */
    static final String DOWN_SYNC_DRAFT = "D";
    /** DownSynced value of a submitted assessment: the next down-sync sends it to the case's camp. */
    static final String DOWN_SYNC_READY = "N";

    private final CaseAccessService caseAccessService;
    private final CaseReviewService caseReviewService;
    private final ClinicalAssessmentCaseRepo caseRepo;
    private final ClinicalAssessmentRepo assessmentRepo;
    private final RetestRequestRepo retestRequestRepo;
    private final DoctorAccessRepo doctorAccessRepo;
    private final CaseEvidenceRepo clock;
    private final CxrAnnotationService annotationService;
    private final BeneficiaryDetailsService beneficiaryDetailsService;
    private final XrayReadingService xrayReadingService;
    private final int lockTimeoutMinutes;

    public AssessmentService(CaseAccessService caseAccessService, CaseReviewService caseReviewService,
                             ClinicalAssessmentCaseRepo caseRepo, ClinicalAssessmentRepo assessmentRepo,
                             RetestRequestRepo retestRequestRepo, DoctorAccessRepo doctorAccessRepo,
                             CaseEvidenceRepo clock, CxrAnnotationService annotationService,
                             BeneficiaryDetailsService beneficiaryDetailsService,
                             XrayReadingService xrayReadingService,
                             @Value("${clinical-assessment.case.lock.timeout-minutes:1440}") int lockTimeoutMinutes) {
        this.caseAccessService = caseAccessService;
        this.caseReviewService = caseReviewService;
        this.caseRepo = caseRepo;
        this.assessmentRepo = assessmentRepo;
        this.retestRequestRepo = retestRequestRepo;
        this.doctorAccessRepo = doctorAccessRepo;
        this.clock = clock;
        this.annotationService = annotationService;
        this.beneficiaryDetailsService = beneficiaryDetailsService;
        this.xrayReadingService = xrayReadingService;
        this.lockTimeoutMinutes = lockTimeoutMinutes;
    }

    /**
     * Saves the case's single draft (created on the first save, updated after). Partly filled forms are fine.
     * Restarts the review time-out; the case status does not change. Returns the case screen data.
     */
    @Transactional
    public CaseDetailsResponse saveDraft(Integer userID, Long caseID, AssessmentRequest request, LocalDate today) {
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        holdReview(userID, caseID);
        checkVisit(c, request.getVisitCode());
        DoctorAccessRepo.Doctor doctor = doctorAccessRepo.findDoctor(userID);

        ClinicalAssessment draft = assessmentRepo
                .findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(caseID)
                .orElseGet(() -> newAssessment(c, userName(doctor, userID)));
        LocalDate assessmentDate = request.getAssessmentDate() != null ? request.getAssessmentDate() : today;
        fill(draft, request, c, doctor, userID, assessmentDate);
        draft.setVisitNo((int) assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(caseID) + 1);
        draft.setVisitCode(request.getVisitCode());
        draft.setRemarks(trimToNull(request.getRemarks()));
        draft.setModifiedBy(userName(doctor, userID));
        draft.setDownSynced(DOWN_SYNC_DRAFT);
        draft = assessmentRepo.save(draft);

        // The markings on the X-ray: replaced when sent, kept as they were when left out.
        if (request.getCxrAnnotations() != null) {
            checkXrayForAnnotations(c, request);
            annotationService.saveWithDraft(c, draft, request.getCxrAnnotations(), userID,
                    doctorName(doctor, userID), userName(doctor, userID));
        }
        logger.info("Draft saved: caseID={}, userID={}", caseID, userID);
        return caseReviewService.details(userID, caseID, today);
    }

    /**
     * Checks the form, saves it as the next visit (the draft becomes this row), applies the outcome to the case,
     * creates retest requests for the camp, cancels open ones on a final answer, and ends the review.
     */
    @Transactional
    public SubmitResponse submit(Integer userID, Long caseID, AssessmentRequest request, LocalDate today) {
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        holdReview(userID, caseID);

        boolean cxrAvailable = hasXrayResult(c);
        LocalDate earliestDate = null;
        if (c.getEvidenceUpdatedAt() != null) {
            earliestDate = c.getEvidenceUpdatedAt().toLocalDate();
        }
        // A pregnant woman or a child aged 3 to 13 (on the assessment date) gets no repeat X-ray.
        LocalDate dateOfBirth = beneficiaryDetailsService.dateOfBirth(c.getBenRegID());
        NoXrayRetestReason noXrayRetest = AssessmentRules.noXrayRetestReason(Boolean.TRUE.equals(c.getIsPregnant()),
                dateOfBirth, request.getAssessmentDate());
        List<String> errors = AssessmentRules.validate(request, cxrAvailable, noXrayRetest, today, earliestDate);
        if (!errors.isEmpty()) {
            throw new BadRequestException(String.join(" ", errors));
        }
        checkVisit(c, request.getVisitCode());
        if (request.getCxrAnnotations() != null) {
            checkXrayForAnnotations(c, request);
        }
        // An adequate CXR: the X-ray order the doctor read must be a chest X-ray of this visit with a result.
        XrayOrderRow xrayOrder = null;
        if (Boolean.TRUE.equals(request.getCxrQualityAdequate())) {
            xrayOrder = xrayReadingService.checkOrder(c, request.getVisitCode(), request.getXrayExternalOrderID());
        }
        AssessmentDecision decision = AssessmentRules.decide(request, noXrayRetest);

        DoctorAccessRepo.Doctor doctor = doctorAccessRepo.findDoctor(userID);
        String by = userName(doctor, userID);
        LocalDateTime now = clock.databaseNow();

        ClinicalAssessment assessment = assessmentRepo
                .findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(caseID)
                .orElseGet(() -> newAssessment(c, by));
        fill(assessment, request, c, doctor, userID, request.getAssessmentDate());
        assessment.setIsDraft(false);
        // Submitted, the X-ray order is kept only with an adequate CXR (it was checked above).
        if (xrayOrder == null) {
            assessment.setXrayExternalOrderID(null);
        }
        assessment.setVisitNo((int) assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(caseID) + 1);
        assessment.setVisitCode(request.getVisitCode());
        assessment.setRemarks(decision.getRemarks());
        assessment.setResultingStatus(decision.getStatus());
        copyCaseFacts(assessment, c);
        assessment.setSubmittedAt(now);
        assessment.setModifiedBy(by);
        assessment.setDownSynced(DOWN_SYNC_READY);
        assessment = assessmentRepo.save(assessment);

        // The doctor's reading becomes the X-ray order's result (and TB confirmed for "Suggestive of TB").
        if (xrayOrder != null) {
            xrayReadingService.record(xrayOrder, request.getOutcome(), caseID, by);
        }

        // The markings on the X-ray images (the ones sent, else the draft's) get version numbers and are final.
        annotationService.saveWithSubmit(c, assessment, request.getCxrAnnotations(), userID,
                doctorName(doctor, userID), by);

        List<RetestRequest> open = retestRequestRepo.findByCaseIDInAndStatusInAndDeletedFalse(List.of(caseID), OPEN);
        if (decision.getStatus() == CaseStatus.COMPLETED) {
            for (RetestRequest openRequest : open) {
                cancel(openRequest, by);
            }
            retestRequestRepo.saveAll(open);
        }
        for (RetestTestType type : decision.getRetests()) {
            if (!hasOpenRequest(open, type)) {
                boolean inadequateCxr = Boolean.FALSE.equals(request.getCxrQualityAdequate());
                String reason = retestReason(type, inadequateCxr);
                retestRequestRepo.save(newRetest(c, assessment.getAssessmentID(), type, reason, now, by));
            }
        }

        if (caseRepo.finishReview(caseID, userID, decision.getStatus().name(),
                request.getOutcome() == null ? null : request.getOutcome().name(), by) != 1) {
            throw new ConflictException(NOT_HOLDING);
        }
        logger.info("Assessment submitted: caseID={}, visit={}, status={}, retests={}", caseID,
                assessment.getVisitNo(), decision.getStatus(), decision.getRetests());
        return new SubmitResponse(caseID, assessment.getAssessmentID(), assessment.getVisitNo(),
                assessment.getVisitCode(), assessment.getXrayExternalOrderID(), decision.getStatus(),
                decision.getRetests());
    }

    /** 400 unless the visit has records of the case's beneficiary (the visitCode the beneficiary API showed). */
    private void checkVisit(ClinicalAssessmentCase c, Long visitCode) {
        if (!beneficiaryDetailsService.isVisitOf(c, visitCode)) {
            throw new BadRequestException(VISIT_NOT_OF_CASE);
        }
    }

    /** Keeps on the submitted assessment why the case was listed and whether she was pregnant, as they were now. */
    private static void copyCaseFacts(ClinicalAssessment assessment, ClinicalAssessmentCase c) {
        assessment.setIsPregnant(Boolean.TRUE.equals(c.getIsPregnant()));
        assessment.setReasonAbnormalCxr(Boolean.TRUE.equals(c.getReasonAbnormalCxr()));
        assessment.setReasonNoCxrHighRisk(Boolean.TRUE.equals(c.getReasonNoCxrHighRisk()));
        assessment.setReasonChild(Boolean.TRUE.equals(c.getReasonChild()));
        assessment.setReasonAiInvalidCxr(Boolean.TRUE.equals(c.getReasonAiInvalidCxr()));
    }

    /**
     * 409 unless the caller holds the review and it has not timed out; restarts the time-out when held.
     */
    private void holdReview(Integer userID, Long caseID) {
        if (caseRepo.holdReview(caseID, userID, lockTimeoutMinutes) != 1) {
            throw new ConflictException(NOT_HOLDING);
        }
    }

    /**
     * 400 when markings are sent but the case has no X-ray ("CXR not available" on the form). Removing markings (an
     * empty list) is always allowed.
     */
    private static void checkXrayForAnnotations(ClinicalAssessmentCase c, AssessmentRequest request) {
        boolean hasMarkings = false;
        for (CxrAnnotationRequest image : request.getCxrAnnotations()) {
            if (!image.getAnnotations().isEmpty()) {
                hasMarkings = true;
            }
        }
        if (hasMarkings && !hasXrayResult(c)) {
            throw new BadRequestException(ANNOTATIONS_NEED_XRAY);
        }
    }

    private static ClinicalAssessment newAssessment(ClinicalAssessmentCase c, String by) {
        ClinicalAssessment a = new ClinicalAssessment();
        a.setCaseID(c.getCaseID());
        a.setBenRegID(c.getBenRegID());
        a.setVanID(c.getVanID());
        a.setIsDraft(true);
        a.setCreatedBy(by);
        return a;
    }

    /**
     * Copies the form and the doctor onto the row. The doctor who saved last is the one shown.
     */
    private static void fill(ClinicalAssessment a, AssessmentRequest r, ClinicalAssessmentCase c,
                             DoctorAccessRepo.Doctor doctor, Integer userID, LocalDate assessmentDate) {
        boolean cxrAvailable = hasXrayResult(c);
        Set<AssessmentAdvice> advice = r.getAdvice() == null ? Set.of() : r.getAdvice();
        a.setAssessmentDate(assessmentDate);
        a.setDoctorUserID(userID);
        a.setDoctorName(doctorName(doctor, userID));
        a.setSpecialistType(specialistType(doctor));
        a.setCxrAvailable(cxrAvailable);
        // Without an X-ray result only "not adequate" is kept (it is what moves the case on).
        Boolean quality = r.getCxrQualityAdequate();
        if (!cxrAvailable && !Boolean.FALSE.equals(quality)) {
            quality = null;
        }
        a.setCxrQualityAdequate(quality);
        a.setXrayExternalOrderID(trimToNull(r.getXrayExternalOrderID()));
        a.setCxrInterpretation(trimToNull(r.getCxrInterpretation()));
        a.setClinicalNotes(trimToNull(r.getClinicalNotes()));
        a.setOutcome(r.getOutcome());
        a.setAdviceNaat(advice.contains(NAAT));
        a.setAdviceRepeatCxr(advice.contains(REPEAT_CXR));
        a.setAdviceReferHigherCentre(advice.contains(REFER_HIGHER_CENTRE));
        a.setAdviceOtherInvestigations(advice.contains(OTHER_INVESTIGATIONS));
        a.setOtherInvestigationDetails(trimToNull(r.getOtherInvestigationDetails()));
    }

    private static RetestRequest newRetest(ClinicalAssessmentCase c, Long assessmentID, RetestTestType type,
                                           String reason, LocalDateTime now, String by) {
        RetestRequest r = new RetestRequest();
        r.setCaseID(c.getCaseID());
        r.setAssessmentID(assessmentID);
        r.setBenRegID(c.getBenRegID());
        r.setVanID(c.getVanID());
        r.setTestType(type);
        r.setReason(reason);
        r.setStatus(RetestStatus.REQUESTED);
        r.setRequestedAt(now);
        r.setCreatedBy(by);
        return r;
    }

    /**
     * A final answer cancels the camp's open requests; a request already delivered is sent again as changed.
     */
    private static void cancel(RetestRequest r, String by) {
        r.setStatus(RetestStatus.CANCELLED);
        r.setModifiedBy(by);
        if ("P".equals(r.getDownSynced())) {
            r.setDownSynced("U");
        }
    }

    /**
     * True when one of the open requests is already for this test.
     */
    private static boolean hasOpenRequest(List<RetestRequest> openRequests, RetestTestType type) {
        for (RetestRequest request : openRequests) {
            if (request.getTestType() == type) {
                return true;
            }
        }
        return false;
    }

    /**
     * Why the camp is asked to redo the test, shown to the camp.
     */
    private static String retestReason(RetestTestType type, boolean inadequateCxr) {
        if (type == RetestTestType.XRAY && inadequateCxr) {
            return AssessmentRules.INADEQUATE_CXR_REMARK;
        }
        if (type == RetestTestType.XRAY) {
            return "Repeat chest X-ray advised by the Clinical Specialist";
        }
        return "NAAT advised by the Clinical Specialist";
    }

    /**
     * The case has an X-ray to read, so the X-ray part of the form is enabled. INVALID counts: the AI could not
     * read it, but the images are there for the doctor.
     */
    private static boolean hasXrayResult(ClinicalAssessmentCase c) {
        return c.getXrayState() == XrayState.ABNORMAL || c.getXrayState() == XrayState.NORMAL
                || c.getXrayState() == XrayState.INVALID;
    }

    /**
     * The doctor's full name; the login name when the full name is empty.
     */
    static String doctorName(DoctorAccessRepo.Doctor doctor, Integer userID) {
        if (doctor != null && doctor.getFullName() != null && !doctor.getFullName().isBlank()) {
            return doctor.getFullName();
        }
        return userName(doctor, userID);
    }

    /**
     * The doctor's specialist type; OTHER when not set.
     */
    private static String specialistType(DoctorAccessRepo.Doctor doctor) {
        if (doctor != null && doctor.getSpecialistType() != null) {
            return doctor.getSpecialistType();
        }
        return "OTHER";
    }

    static String userName(DoctorAccessRepo.Doctor doctor, Integer userID) {
        return doctor != null && doctor.getUserName() != null ? doctor.getUserName() : String.valueOf(userID);
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
