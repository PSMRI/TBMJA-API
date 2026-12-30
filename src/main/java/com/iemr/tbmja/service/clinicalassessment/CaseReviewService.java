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

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCardRow;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentView;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseCard;
import com.iemr.tbmja.dto.clinicalassessment.CaseDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.InReviewInfo;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.CaseListRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;

/**
 * The case screen: view a case, take it for review (the Review button), and its previous assessments.
 * <p>
 * Review and draft save lock the case for the caller (a submit locks it only while it runs). There is no Cancel:
 * the lock ends when the doctor submits, or after {@code clinical-assessment.case.lock.timeout-minutes} with no
 * Review or draft save (then another doctor may take it, and {@link com.iemr.tbmja.job.ReviewExpiryJob} puts it back
 * in its tab).
 */
@Service
public class CaseReviewService {

    private static final Logger logger = LoggerFactory.getLogger(CaseReviewService.class);

    static final String ALREADY_COMPLETED = "This case is already completed.";
    static final String CANNOT_REVIEW = "This case cannot be reviewed now.";
    private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);

    private final CaseAccessService caseAccessService;
    private final ClinicalAssessmentCaseRepo caseRepo;
    private final CaseListRepo caseListRepo;
    private final ClinicalAssessmentRepo assessmentRepo;
    private final RetestRequestRepo retestRequestRepo;
    private final DoctorAccessRepo doctorAccessRepo;
    private final CxrAnnotationService annotationService;
    private final int lockTimeoutMinutes;

    public CaseReviewService(CaseAccessService caseAccessService, ClinicalAssessmentCaseRepo caseRepo,
                             CaseListRepo caseListRepo, ClinicalAssessmentRepo assessmentRepo,
                             RetestRequestRepo retestRequestRepo,
                             DoctorAccessRepo doctorAccessRepo, CxrAnnotationService annotationService,
                             @Value("${clinical-assessment.case.lock.timeout-minutes:1440}") int lockTimeoutMinutes) {
        this.caseAccessService = caseAccessService;
        this.caseRepo = caseRepo;
        this.caseListRepo = caseListRepo;
        this.assessmentRepo = assessmentRepo;
        this.retestRequestRepo = retestRequestRepo;
        this.doctorAccessRepo = doctorAccessRepo;
        this.annotationService = annotationService;
        this.lockTimeoutMinutes = lockTimeoutMinutes;
    }

    /**
     * View the case: card, who reviews it until when, and the draft. Changes nothing.
     */
    public CaseDetailsResponse details(Integer userID, Long caseID, LocalDate today) {
        caseAccessService.visibleCase(userID, caseID);
        return view(userID, caseID, today);
    }

    /**
     * The Review button. The caller takes the case (or refreshes their own lock). 409 when another active doctor
     * holds it and the lock has not timed out ("In review by Dr X until ..."), or when the case is completed.
     */
    @Transactional
    public CaseDetailsResponse review(Integer userID, Long caseID, LocalDate today) {
        caseAccessService.visibleCase(userID, caseID);
        lockCase(userID, caseID, today);
        logger.info("Review: caseID={} taken by userID={}", caseID, userID);
        return view(userID, caseID, today);
    }

    /**
     * Locks the case for the caller, used by Review, draft save and submit. No lock (or a timed-out one, or one held
     * by a doctor who is no longer an active Clinical Specialist): the caller gets it. The caller's own lock: it is
     * refreshed. Another doctor's lock, or a completed / withdrawn case: 409 and nothing changes. Runs inside the
     * caller's transaction, so the lock is undone when the caller's save fails.
     */
    public void lockCase(Integer userID, Long caseID, LocalDate today) {
        String by = doctorAccessRepo.findUserName(userID);
        if (caseRepo.takeReview(caseID, userID, lockTimeoutMinutes, by != null ? by : String.valueOf(userID)) == 0) {
            throw refused(userID, caseID, today);
        }
    }

    /**
     * All assessments of the case: the draft first (if one is saved, {@code draft = true}), then the submitted
     * ones ("Previous Visits"), newest first. With {@code visitCode}, only the assessments of that camp visit. Empty
     * when nothing is saved yet (or nothing for that visit).
     */
    public List<AssessmentView> previousAssessments(Integer userID, Long caseID, Long visitCode) {
        caseAccessService.visibleCase(userID, caseID);
        List<ClinicalAssessment> shown = new ArrayList<>();

        // 1. The draft, if the doctor has saved one.
        Optional<ClinicalAssessment> draft =
                assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(caseID);
        if (draft.isPresent() && isOfVisit(draft.get(), visitCode)) {
            shown.add(draft.get());
        }

        // 2. The submitted assessments, newest visit first.
        for (ClinicalAssessment submitted :
                assessmentRepo.findByCaseIDAndIsDraftFalseAndDeletedFalseOrderByVisitNoDesc(caseID)) {
            if (isOfVisit(submitted, visitCode)) {
                shown.add(submitted);
            }
        }

        // 3. The X-ray markings of all of them at once.
        List<Long> assessmentIDs = new ArrayList<>();
        for (ClinicalAssessment a : shown) {
            assessmentIDs.add(a.getAssessmentID());
        }
        Map<Long, List<AnnotationVersionResponse>> annotations = annotationService.ofAssessments(caseID, assessmentIDs);
        List<AssessmentView> result = new ArrayList<>();
        for (ClinicalAssessment a : shown) {
            result.add(toView(a, annotations.getOrDefault(a.getAssessmentID(), List.of())));
        }
        return result;
    }

    /** True when no visit is asked for, or the assessment is for that visit. */
    private static boolean isOfVisit(ClinicalAssessment a, Long visitCode) {
        return visitCode == null || visitCode.equals(a.getVisitCode());
    }

    /**
     * Why Review was refused, read after the conditional UPDATE matched nothing.
     */
    private ConflictException refused(Integer userID, Long caseID, LocalDate today) {
        CaseCard card = card(userID, caseID, today);
        if (card.getStatus() == CaseStatus.COMPLETED) {
            return new ConflictException(ALREADY_COMPLETED);
        }
        if (card.getInReview().isInReview()) {
            InReviewInfo review = card.getInReview();
            String doctor = review.getByDoctor() != null ? "Dr " + review.getByDoctor() : "another doctor";
            String until = review.getLockedUntil() != null ? " until " + UNTIL.format(review.getLockedUntil()) : "";
            return new ConflictException("In review by " + doctor + until + ".");
        }
        return new ConflictException(CANNOT_REVIEW);
    }

    private CaseDetailsResponse view(Integer userID, Long caseID, LocalDate today) {
        CaseCard card = card(userID, caseID, today);
        AssessmentView draft = assessmentRepo.findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(
                        caseID)
                .map(this::toView).orElse(null);
        return new CaseDetailsResponse(card, draft, card.getInReview().isMine());
    }

    private CaseCard card(Integer userID, Long caseID, LocalDate today) {
        CaseCardRow row = caseListRepo.findCard(caseID).orElseThrow(() -> new NotFoundException(
                CaseAccessService.CASE_NOT_FOUND));
        // The tests still waiting at the camp, each once (XRAY before NAAT).
        Set<RetestTestType> openTests = EnumSet.noneOf(RetestTestType.class);
        List<RetestStatus> openStatuses = List.of(RetestStatus.REQUESTED, RetestStatus.ORDERED);
        for (RetestRequest request : retestRequestRepo.findByCaseIDInAndStatusInAndDeletedFalse(List.of(caseID),
                openStatuses)) {
            openTests.add(request.getTestType());
        }
        List<RetestTestType> openRetests = new ArrayList<>(openTests);
        return CaseListService.toCard(row, openRetests, userID, today, lockTimeoutMinutes);
    }

    /** The assessment as shown, with the markings on the X-ray saved with it. */
    AssessmentView toView(ClinicalAssessment a) {
        return toView(a, annotationService.ofAssessment(a.getCaseID(), a.getAssessmentID()));
    }

    private AssessmentView toView(ClinicalAssessment a, List<AnnotationVersionResponse> annotations) {
        boolean draft = Boolean.TRUE.equals(a.getIsDraft());
        return new AssessmentView(a.getAssessmentID(), draft ? null : a.getVisitNo(), a.getVisitCode(), draft,
                a.getAssessmentDate(),
                a.getDoctorUserID(), a.getDoctorName(), a.getSpecialisation(), a.getCxrAvailable(),
                a.getCxrQualityAdequate(), a.getXrayExternalOrderID(), a.getCxrInterpretation(),
                a.getClinicalNotes(), a.getCxrInterpretationCategories(), a.getCxrInterpretationSubOptions(),
                a.getCxrOtherFindings(),
                a.getSeverityGrade(), a.getAbnormalityLocationOtherSites(),
                a.getOutcome(), a.getOutcomeSubConditions(), a.getOtherNonRespiratoryCondition(),
                Boolean.TRUE.equals(a.getAdviceNaat()), Boolean.TRUE.equals(a.getAdviceRepeatCxr()),
                Boolean.TRUE.equals(a.getAdviceReferHigherCentre()),
                Boolean.TRUE.equals(a.getAdviceOtherInvestigations()), Boolean.TRUE.equals(a.getAdviceNone()),
                a.getOtherInvestigationDetails(), a.getRemarks(), a.getResultingStatus(), a.getSubmittedAt(),
                a.getLastModDate() != null ? a.getLastModDate() : a.getCreatedDate(),
                annotations,
                draft ? null : Boolean.TRUE.equals(a.getIsPregnant()), draft ? null : listingReasons(a));
    }

    /** The listing reasons copied onto a submitted assessment, in the same order as on the case card. */
    private static List<ListingReason> listingReasons(ClinicalAssessment a) {
        List<ListingReason> reasons = new ArrayList<>();
        if (Boolean.TRUE.equals(a.getReasonAbnormalCxr())) {
            reasons.add(ListingReason.ABNORMAL_CXR);
        }
        if (Boolean.TRUE.equals(a.getReasonNoCxrHighRisk())) {
            reasons.add(ListingReason.NO_CXR_HIGH_RISK);
        }
        if (Boolean.TRUE.equals(a.getReasonChild())) {
            reasons.add(ListingReason.CHILD);
        }
        if (Boolean.TRUE.equals(a.getReasonAiInvalidCxr())) {
            reasons.add(ListingReason.GOVT_TEST_AWAITING_RESULT);
        }
        return reasons;
    }
}
