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
package com.iemr.tbmja.controller.clinicalassessment;

import java.util.List;
import java.time.LocalDate;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentView;
import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseCountsResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseListRequest;
import com.iemr.tbmja.dto.clinicalassessment.CaseListResponse;
import com.iemr.tbmja.dto.clinicalassessment.SubmitResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.BeneficiaryDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDownloadResponse;
import com.iemr.tbmja.dto.common.ApiResponse;
import com.iemr.tbmja.service.clinicalassessment.AssessmentService;
import com.iemr.tbmja.service.clinicalassessment.BeneficiaryDetailsService;
import com.iemr.tbmja.service.clinicalassessment.CaseDocumentService;
import com.iemr.tbmja.service.clinicalassessment.CaseListService;
import com.iemr.tbmja.service.clinicalassessment.CaseReviewService;
import com.iemr.tbmja.service.clinicalassessment.DoctorAccessService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Clinical Specialist web module: the doctor's camps, case list and assessments. Errors are turned into
 * responses by {@link com.iemr.tbmja.exception.GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/clinicalAssessment")
@Tag(name = "Clinical Assessment", description = "Clinical Specialist case listing and assessment")
public class ClinicalAssessmentController {

    private final DoctorAccessService doctorAccessService;
    private final CaseListService caseListService;
    private final BeneficiaryDetailsService beneficiaryDetailsService;
    private final CaseDocumentService caseDocumentService;
    private final CaseReviewService caseReviewService;
    private final AssessmentService assessmentService;

    public ClinicalAssessmentController(DoctorAccessService doctorAccessService, CaseListService caseListService,
                                        BeneficiaryDetailsService beneficiaryDetailsService,
                                        CaseDocumentService caseDocumentService,
                                        CaseReviewService caseReviewService, AssessmentService assessmentService) {
        this.doctorAccessService = doctorAccessService;
        this.caseListService = caseListService;
        this.beneficiaryDetailsService = beneficiaryDetailsService;
        this.caseDocumentService = caseDocumentService;
        this.caseReviewService = caseReviewService;
        this.assessmentService = assessmentService;
    }

    @GetMapping("/camps")
    @Operation(summary = "Camps linked to the logged-in doctor", description = "For the camp filter. 403 if the caller "
            + "is not an active Clinical Specialist.")
    public ResponseEntity<ApiResponse<List<CampResponse>>> camps(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID) {
        return ResponseEntity.ok(ApiResponse.success(doctorAccessService.linkedCamps(userID)));
    }

    @GetMapping("/counts")
    @Operation(summary = "Tab counts of the doctor's cases", description = "All linked camps, or one camp with vanID. "
            + "aiInvalidCxr=true counts the tab of reason D (government-machine test awaiting its result, with "
            + "documents), false the tab of the other rules, none all cases. "
            + "403 if vanID is not linked to the doctor.")
    public ResponseEntity<ApiResponse<CaseCountsResponse>> counts(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
            @RequestParam(required = false) Integer vanID,
            @RequestParam(required = false) Boolean aiInvalidCxr) {
        return ResponseEntity.ok(ApiResponse.success(caseListService.counts(userID, vanID, aiInvalidCxr)));
    }

    @PostMapping("/list")
    @Operation(summary = "One page of the doctor's case cards", description = "Pending (Initial / Re-review) or "
            + "Completed, with camp filter, search and sort. 400 for an invalid request, 403 if vanID is not linked.")
    public ResponseEntity<ApiResponse<CaseListResponse>> list(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
            @Valid @RequestBody CaseListRequest request) {
        return ResponseEntity.ok(ApiResponse.success(caseListService.list(userID, request, LocalDate.now())));
    }

    @GetMapping("/case/{caseID}/beneficiary")
    @Operation(summary = "Everything about the beneficiary of a case", description = "Profile and the list of "
            + "visits, then the screenings, general examinations, vitals, body measurements, OPD visits, device "
            + "orders with results, TB suspected and confirmed records of one visit: visitCode, else the newest TB "
            + "screening's visit. View only. 404 if the case is not in the doctor's camps or the visit has no "
            + "records of this beneficiary.")
    public ResponseEntity<ApiResponse<BeneficiaryDetailsResponse>> beneficiary(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
            @PathVariable Long caseID, @RequestParam(required = false) Long visitCode) {
        return ResponseEntity.ok(
                ApiResponse.success(beneficiaryDetailsService.details(userID, caseID, visitCode, LocalDate.now())));
    }

    @GetMapping("/case/{caseID}/documents/{documentID}")
    @Operation(summary = "Short-lived link to a test document of a case", description = "X-ray image, CAD report or "
            + "NAAT report, by the documentID from the beneficiary details. The link works for 5 minutes. 404 if the "
            + "case or document is not visible to the doctor, or the file has not reached the server yet.")
    public ResponseEntity<ApiResponse<DocumentDownloadResponse>> document(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID,
            @PathVariable Long documentID) {
        return ResponseEntity.ok(ApiResponse.success(caseDocumentService.link(userID, caseID, documentID)));
    }

    @GetMapping("/case/{caseID}")
    @Operation(summary = "Case screen header", description = "Case card (status, reasons, indicators, who reviews it "
            + "and until when) and the current draft. View only. 404 if the case is not in the doctor's camps.")
    public ResponseEntity<ApiResponse<CaseDetailsResponse>> caseDetails(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID) {
        return ResponseEntity.ok(ApiResponse.success(caseReviewService.details(userID, caseID, LocalDate.now())));
    }

    @PostMapping("/case/{caseID}/review")
    @Operation(summary = "Review button: take the case for review", description = "Locks the case for the caller "
            + "until they submit or the lock times out (no Review or draft save for the configured time). Clicking "
            + "again refreshes the lock. 409 if another doctor holds it or the case is completed.")
    public ResponseEntity<ApiResponse<CaseDetailsResponse>> review(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID) {
        return ResponseEntity.ok(ApiResponse.success(caseReviewService.review(userID, caseID, LocalDate.now())));
    }

    @GetMapping("/case/{caseID}/assessments")
    @Operation(summary = "Assessments of a case", description = "The draft first (draft = true), if one is saved, "
            + "then the submitted assessments (Previous Visits), newest first. With visitCode, only the assessments "
            + "of that camp visit.")
    public ResponseEntity<ApiResponse<List<AssessmentView>>> previousAssessments(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID,
            @RequestParam(required = false) Long visitCode) {
        return ResponseEntity.ok(
                ApiResponse.success(caseReviewService.previousAssessments(userID, caseID, visitCode)));
    }

    @PostMapping("/case/{caseID}/assessment/draft")
    @Operation(summary = "Save the assessment form as a draft", description = "Partly filled forms are fine. Only the "
            +
            "doctor holding the review (409 otherwise). Restarts the review time-out; the case status does not change.")
    public ResponseEntity<ApiResponse<CaseDetailsResponse>> saveDraft(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID,
            @Valid @RequestBody AssessmentRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Draft saved",
                assessmentService.saveDraft(userID, caseID, request, LocalDate.now())));
    }

    @PostMapping("/case/{caseID}/assessment/submit")
    @Operation(summary = "Submit the assessment", description = "Checks the form (400 with every problem), saves it as "
            + "the next visit, moves the case to Completed or Pending Re-review, sends retest requests to the camp and "
            + "ends the review. Only the doctor holding the review (409 otherwise). With fromCXRAssessment=true (the "
            + "CXR Assessment tab): xrayExternalOrderID must be the beneficiary's latest chest X-ray order (not "
            + "closed), the outcome must be NORMAL, SUGGESTIVE_OF_TB, NOT_SUGGESTIVE_OF_TB or INCONCLUSIVE, and the "
            + "reading becomes that X-ray's result: its result row is overwritten (created when it has none) and the "
            + "order is completed, both sent to the camp. Inconclusive keeps the result.")
    public ResponseEntity<ApiResponse<SubmitResponse>> submit(
            @RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID, @PathVariable Long caseID,
            @RequestParam(required = false, defaultValue = "false") boolean fromCXRAssessment,
            @Valid @RequestBody AssessmentRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Assessment submitted",
                assessmentService.submit(userID, caseID, request, fromCXRAssessment, LocalDate.now())));
    }
}
