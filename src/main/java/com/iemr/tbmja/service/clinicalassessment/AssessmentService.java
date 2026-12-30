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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.iemr.tbmja.data.enums.AbnormalityLocation;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.ClinicalAssessment;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.LatestXrayOrder;
import com.iemr.tbmja.dto.clinicalassessment.CaseDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.SubmitResponse;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentRepo;
import com.iemr.tbmja.repo.iemr.DiagnosticResultRepo;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.AssessmentRules;
import com.iemr.tbmja.service.clinicalassessment.assessment.CxrInterpretationJson;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentDecision;

/**
 * Draft save and submit of the assessment form. Both save what the UI sends, without form rules. Both lock the case
 * for the caller (409 when another doctor holds it). Submit saves the assessment as the next visit, moves the case
 * on, sends retest requests to the camp and ends the review, all in one transaction.
 */
@Service
public class AssessmentService {

    private static final Logger logger = LoggerFactory.getLogger(AssessmentService.class);

    static final String CASE_CHANGED = "This case was changed by someone else. Please open it again.";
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
    private final DiagnosticResultRepo diagnosticResultRepo;
    private final CxrResultService cxrResultService;

    public AssessmentService(CaseAccessService caseAccessService, CaseReviewService caseReviewService,
                             ClinicalAssessmentCaseRepo caseRepo, ClinicalAssessmentRepo assessmentRepo,
                             RetestRequestRepo retestRequestRepo, DoctorAccessRepo doctorAccessRepo,
                             CaseEvidenceRepo clock, CxrAnnotationService annotationService,
                             BeneficiaryDetailsService beneficiaryDetailsService,
                             DiagnosticResultRepo diagnosticResultRepo, CxrResultService cxrResultService) {
        this.caseAccessService = caseAccessService;
        this.caseReviewService = caseReviewService;
        this.caseRepo = caseRepo;
        this.assessmentRepo = assessmentRepo;
        this.retestRequestRepo = retestRequestRepo;
        this.doctorAccessRepo = doctorAccessRepo;
        this.clock = clock;
        this.annotationService = annotationService;
        this.beneficiaryDetailsService = beneficiaryDetailsService;
        this.diagnosticResultRepo = diagnosticResultRepo;
        this.cxrResultService = cxrResultService;
    }

    /**
     * Saves the case's single draft (created on the first save, updated after). Partly filled forms are fine.
     * The case must be unlocked or locked by the caller (409 otherwise); it is then locked for the caller (In
     * review) and the review time-out restarts. All in one transaction: a failed save leaves no lock. Returns the
     * case screen data.
     */
    @Transactional
    public CaseDetailsResponse saveDraft(Integer userID, Long caseID, AssessmentRequest request, LocalDate today) {
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        caseReviewService.lockCase(userID, caseID, today);
        checkVisit(c, request.getVisitCode());
        checkCxrInterpretationCodes(request);
        DoctorAccessRepo.Doctor doctor = doctorAccessRepo.findDoctor(userID);

        ClinicalAssessment draft = assessmentRepo
                .findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(caseID)
                .orElseGet(() -> newAssessment(c, userName(doctor, userID)));
        fill(draft, request, c, doctor, userID, dateOrToday(request, today));
        draft.setVisitNo((int) assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(caseID) + 1);
        draft.setVisitCode(request.getVisitCode());
        draft.setRemarks(trimToNull(request.getRemarks()));
        draft.setModifiedBy(userName(doctor, userID));
        draft.setDownSynced(DOWN_SYNC_DRAFT);
        draft = assessmentRepo.save(draft);

        // The markings on the X-ray: replaced when sent, kept as they were when left out.
        if (request.getCxrAnnotations() != null) {
            annotationService.saveWithDraft(c, draft, request.getCxrAnnotations(), userID,
                    doctorName(doctor, userID), userName(doctor, userID));
        }
        logger.info("Draft saved: caseID={}, userID={}", caseID, userID);
        return caseReviewService.details(userID, caseID, today);
    }

    /**
     * Submits the form. No form rules: what the UI sends is saved as it is, and only the action follows from it
     * (new status, retests for the camp, remarks; see {@link AssessmentRules#decide}). The outcome is also written
     * to the result of the X-ray the doctor read, when the UI sent its xrayExternalOrderID.
     * <p>
     * From the CXR Assessment tab (fromCXRAssessment): the X-ray order and an old-form outcome are required, and the
     * doctor's reading becomes the result of the beneficiary's latest chest X-ray (see {@link CxrResultService}).
     * <p>
     * The case must be unlocked or locked by the caller (409 otherwise). An unlocked case is locked only while the
     * submit runs, so no other doctor can take it midway; the submit clears the lock. One transaction: a failed
     * submit leaves the case as it was.
     */
    @Transactional
    public SubmitResponse submit(Integer userID, Long caseID, AssessmentRequest request, boolean fromCxrAssessment,
                                 LocalDate today) {
        // 1. The doctor may work on this case: it is on their camps and no other doctor holds it.
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        caseReviewService.lockCase(userID, caseID, today);

        // 2. The visit must be this beneficiary's, and the form's "required when chosen" fields must be filled.
        checkVisit(c, request.getVisitCode());
        checkCxrInterpretationCodes(request);
        CxrInterpretationCategory missingOtherSites = AssessmentRules.categoryMissingOtherSites(request);
        if (missingOtherSites != null) {
            throw new BadRequestException(String.format(AssessmentRules.OTHER_SITES_REQUIRED, missingOtherSites));
        }
        if (AssessmentRules.adviceNoneWithOtherAdvice(request)) {
            throw new BadRequestException(AssessmentRules.ADVICE_NONE_WITH_OTHER_ADVICE);
        }
        if (AssessmentRules.otherInvestigationDetailsMissing(request)) {
            throw new BadRequestException(AssessmentRules.OTHER_INVESTIGATION_DETAILS_REQUIRED);
        }
        if (AssessmentRules.cxrSubOptionWithoutItsCategory(request)) {
            throw new BadRequestException(AssessmentRules.CXR_SUB_OPTION_NOT_OF_CATEGORY);
        }
        String outcomeProblem = AssessmentRules.outcomeDetailsProblem(request);
        if (outcomeProblem != null) {
            throw new BadRequestException(outcomeProblem);
        }
        // From the CXR Assessment tab: the X-ray whose result the reading replaces must be the latest one.
        LatestXrayOrder cxrOrder = null;
        if (fromCxrAssessment) {
            cxrOrder = cxrResultService.checkOrder(c, request);
        }

        // 3. What the form means for the case: new status, retests and remarks. The remarks must fit the column.
        LocalDate assessmentDate = dateOrToday(request, today);
        NoXrayRetestReason noXrayRetest = noXrayRetestReason(c, assessmentDate);
        AssessmentDecision decision = AssessmentRules.decide(request, noXrayRetest);
        if (AssessmentRules.remarksTooLong(decision)) {
            throw new BadRequestException(AssessmentRules.REMARKS_TOO_LONG);
        }

        DoctorAccessRepo.Doctor doctor = doctorAccessRepo.findDoctor(userID);
        String by = userName(doctor, userID);
        LocalDateTime now = clock.databaseNow();

        // 4. Save the form as the next visit (the draft, if any, becomes this visit).
        ClinicalAssessment assessment = saveSubmitted(c, request, decision, doctor, userID, assessmentDate, now);

        // 5. The doctor's outcome on the result of the X-ray they read (only when the UI sent that X-ray). From the
        //    CXR Assessment tab the reading becomes that X-ray's result.
        if (cxrOrder != null) {
            cxrResultService.writeResult(c, cxrOrder, request.getOutcome(), by);
        } else {
            saveOutcomeOnXrayResult(c, request, by);
        }

        // 6. The X-ray markings (the ones sent, else the draft's) get version numbers and become final.
        annotationService.saveWithSubmit(c, assessment, request.getCxrAnnotations(), userID,
                doctorName(doctor, userID), by);

        // 7. Retest requests for the camp.
        updateRetests(c, assessment, request, decision, now, by);

        // 8. The case gets its new status and outcome, and the lock is cleared.
        String outcome = request.getOutcome() == null ? null : request.getOutcome().name();
        if (caseRepo.finishReview(caseID, userID, decision.getStatus().name(), outcome, by) != 1) {
            throw new ConflictException(CASE_CHANGED);
        }

        logger.info("Assessment submitted: caseID={}, visit={}, status={}, retests={}", caseID,
                assessment.getVisitNo(), decision.getStatus(), decision.getRetests());
        return new SubmitResponse(caseID, assessment.getAssessmentID(), assessment.getVisitNo(),
                assessment.getVisitCode(), assessment.getXrayExternalOrderID(), decision.getStatus(),
                decision.getRetests());
    }

    /**
     * Writes the doctor's outcome (e.g. SUGGESTIVE_OF_TB) to tb_diagnostic_result.clinical_assessment_result of the
     * X-ray the doctor read. Does nothing when no xrayExternalOrderID or no outcome was sent, or when the ID is not a
     * chest X-ray of this beneficiary with a result.
     */
    private void saveOutcomeOnXrayResult(ClinicalAssessmentCase c, AssessmentRequest request, String by) {
        String externalOrderID = trimToNull(request.getXrayExternalOrderID());
        if (externalOrderID == null || request.getOutcome() == null) {
            return;
        }
        Optional<Long> resultID = diagnosticResultRepo.findLatestXrayResultID(externalOrderID, c.getBeneficiaryID());
        if (resultID.isEmpty()) {
            logger.info("Outcome not saved on an X-ray result: caseID={}, order {} is not a chest X-ray of this "
                    + "beneficiary with a result", c.getCaseID(), externalOrderID);
            return;
        }
        diagnosticResultRepo.saveClinicalAssessmentResult(resultID.get(), request.getOutcome().name(), by);
        logger.info("Outcome saved on X-ray result: caseID={}, resultID={}, outcome={}", c.getCaseID(),
                resultID.get(), request.getOutcome());
    }

    /** The assessment date sent, or today when none was sent. */
    private static LocalDate dateOrToday(AssessmentRequest request, LocalDate today) {
        if (request.getAssessmentDate() != null) {
            return request.getAssessmentDate();
        }
        return today;
    }

    /** PREGNANT or CHILD (aged 3 to 13 on the assessment date) when no repeat X-ray may be asked; else null. */
    private NoXrayRetestReason noXrayRetestReason(ClinicalAssessmentCase c, LocalDate assessmentDate) {
        boolean pregnant = Boolean.TRUE.equals(c.getIsPregnant());
        LocalDate dateOfBirth = beneficiaryDetailsService.dateOfBirth(c.getBenRegID());
        return AssessmentRules.noXrayRetestReason(pregnant, dateOfBirth, assessmentDate);
    }

    /** Saves the form as the case's next submitted visit: the draft row when there is one, else a new row. */
    private ClinicalAssessment saveSubmitted(ClinicalAssessmentCase c, AssessmentRequest request,
                                             AssessmentDecision decision, DoctorAccessRepo.Doctor doctor,
                                             Integer userID, LocalDate assessmentDate, LocalDateTime now) {
        String by = userName(doctor, userID);
        ClinicalAssessment assessment = assessmentRepo
                .findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(c.getCaseID())
                .orElseGet(() -> newAssessment(c, by));
        fill(assessment, request, c, doctor, userID, assessmentDate);
        int submittedVisits = (int) assessmentRepo.countByCaseIDAndIsDraftFalseAndDeletedFalse(c.getCaseID());
        assessment.setIsDraft(false);
        assessment.setVisitNo(submittedVisits + 1);
        assessment.setVisitCode(request.getVisitCode());
        assessment.setRemarks(decision.getRemarks());
        assessment.setResultingStatus(decision.getStatus());
        copyCaseFacts(assessment, c);
        assessment.setSubmittedAt(now);
        assessment.setModifiedBy(by);
        assessment.setDownSynced(DOWN_SYNC_READY);
        return assessmentRepo.save(assessment);
    }

    /**
     * A completed or referred (REFER_HC) case cancels the camp's open retest requests. Each retest the decision asks
     * for is created, unless one for that test is already open.
     */
    private void updateRetests(ClinicalAssessmentCase c, ClinicalAssessment assessment, AssessmentRequest request,
                               AssessmentDecision decision, LocalDateTime now, String by) {
        List<RetestRequest> open = retestRequestRepo.findByCaseIDInAndStatusInAndDeletedFalse(
                List.of(c.getCaseID()), OPEN);
        boolean caseClosed = decision.getStatus() == CaseStatus.COMPLETED
                || decision.getStatus() == CaseStatus.REFER_HC;
        if (caseClosed) {
            for (RetestRequest openRequest : open) {
                cancel(openRequest, by);
            }
            retestRequestRepo.saveAll(open);
        }

        boolean inadequateCxr = Boolean.FALSE.equals(request.getCxrQualityAdequate());
        for (RetestTestType type : decision.getRetests()) {
            if (hasOpenRequest(open, type)) {
                continue;
            }
            String reason = retestReason(type, inadequateCxr);
            retestRequestRepo.save(newRetest(c, assessment.getAssessmentID(), type, reason, now, by));
        }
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
     * Copies the form, as sent, and the doctor onto the row. The doctor who saved last is the one shown.
     * CxrAvailable records whether the case had an X-ray result at the time.
     */
    private static void fill(ClinicalAssessment a, AssessmentRequest r, ClinicalAssessmentCase c,
                             DoctorAccessRepo.Doctor doctor, Integer userID, LocalDate assessmentDate) {
        boolean cxrAvailable = hasXrayResult(c);
        Set<AssessmentAdvice> advice = r.getAdvice() == null ? Set.of() : r.getAdvice();
        a.setAssessmentDate(assessmentDate);
        a.setDoctorUserID(userID);
        a.setDoctorName(doctorName(doctor, userID));
        a.setSpecialisation(doctor == null ? null : doctor.getSpecialisation());
        a.setCxrAvailable(cxrAvailable);
        a.setCxrQualityAdequate(r.getCxrQualityAdequate());
        a.setXrayExternalOrderID(trimToNull(r.getXrayExternalOrderID()));
        a.setCxrInterpretation(trimToNull(r.getCxrInterpretation()));
        a.setClinicalNotes(trimToNull(r.getClinicalNotes()));
        a.setCxrInterpretationCategories(trimToNull(r.getCxrInterpretationCategories()));
        a.setCxrInterpretationSubOptions(trimToNull(r.getCxrInterpretationSubOptions()));
        a.setCxrOtherFindings(otherFindingsIfChosen(r));
        a.setSeverityGrade(trimToNull(r.getSeverityGrade()));
        a.setAbnormalityLocationOtherSites(otherSitesIfChosen(r));
        a.setOutcome(r.getOutcome());
        a.setOutcomeSubConditions(r.getOutcomeSubConditions());
        a.setOtherNonRespiratoryCondition(otherNonRespiratoryIfChosen(r));
        a.setAdviceNaat(advice.contains(NAAT));
        a.setAdviceRepeatCxr(advice.contains(REPEAT_CXR));
        a.setAdviceReferHigherCentre(advice.contains(REFER_HIGHER_CENTRE));
        a.setAdviceOtherInvestigations(advice.contains(OTHER_INVESTIGATIONS));
        a.setAdviceNone(advice.contains(AssessmentAdvice.NONE));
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

    static String userName(DoctorAccessRepo.Doctor doctor, Integer userID) {
        return doctor != null && doctor.getUserName() != null ? doctor.getUserName() : String.valueOf(userID);
    }

    /**
     * The "Other sites" texts as JSON, only of the categories with OTHER_SITES among their locations; null when
     * there are none.
     */
    private static String otherSitesIfChosen(AssessmentRequest r) {
        Map<CxrInterpretationCategory, Set<AbnormalityLocation>> locations = CxrInterpretationJson
                .locations(r.getCxrInterpretationSubOptions());
        Map<CxrInterpretationCategory, String> otherSites = CxrInterpretationJson
                .otherSites(r.getAbnormalityLocationOtherSites());
        Map<CxrInterpretationCategory, String> kept = new EnumMap<>(CxrInterpretationCategory.class);
        for (Map.Entry<CxrInterpretationCategory, String> entry : otherSites.entrySet()) {
            Set<AbnormalityLocation> ofCategory = locations.get(entry.getKey());
            boolean otherSitesChosen = ofCategory != null && ofCategory.contains(AbnormalityLocation.OTHER_SITES);
            if (otherSitesChosen && !entry.getValue().isEmpty()) {
                kept.put(entry.getKey(), entry.getValue());
            }
        }
        return CxrInterpretationJson.otherSitesText(kept);
    }

    /**
     * 400 unless the CXR interpretation JSON text (with the locations of abnormality) and the "Other sites" text are
     * well formed and hold only known codes (draft and submit).
     */
    private static void checkCxrInterpretationCodes(AssessmentRequest r) {
        CxrInterpretationJson.categories(r.getCxrInterpretationCategories());
        CxrInterpretationJson.subOptions(r.getCxrInterpretationSubOptions());
        CxrInterpretationJson.locations(r.getCxrInterpretationSubOptions());
        CxrInterpretationJson.otherSites(r.getAbnormalityLocationOtherSites());
    }

    /** The "Other findings" text, only when OTHER_FINDINGS is chosen. */
    private static String otherFindingsIfChosen(AssessmentRequest r) {
        Set<CxrInterpretationCategory> categories = CxrInterpretationJson.categories(r.getCxrInterpretationCategories());
        if (!categories.contains(CxrInterpretationCategory.OTHER_FINDINGS)) {
            return null;
        }
        return trimToNull(r.getCxrOtherFindings());
    }

    /** The "Other non-respiratory condition" text, only with that outcome. */
    private static String otherNonRespiratoryIfChosen(AssessmentRequest r) {
        if (r.getOutcome() != AssessmentOutcome.OTHER_NON_RESPIRATORY) {
            return null;
        }
        return trimToNull(r.getOtherNonRespiratoryCondition());
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
