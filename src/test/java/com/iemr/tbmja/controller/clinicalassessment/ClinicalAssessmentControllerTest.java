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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.CaseType;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseCountsResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseListRequest;
import com.iemr.tbmja.dto.clinicalassessment.CaseListResponse;
import com.iemr.tbmja.dto.clinicalassessment.SubmitResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.BeneficiaryDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDownloadResponse;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.exception.ConflictException;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.exception.GlobalExceptionHandler;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.service.clinicalassessment.AssessmentService;
import com.iemr.tbmja.service.clinicalassessment.BeneficiaryDetailsService;
import com.iemr.tbmja.service.clinicalassessment.CaseDocumentService;
import com.iemr.tbmja.service.clinicalassessment.CaseListService;
import com.iemr.tbmja.service.clinicalassessment.CaseReviewService;
import com.iemr.tbmja.service.clinicalassessment.DoctorAccessService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;

class ClinicalAssessmentControllerTest {

	private DoctorAccessService doctorAccessService;
	private CaseListService caseListService;
	private BeneficiaryDetailsService beneficiaryDetailsService;
	private CaseDocumentService caseDocumentService;
	private CaseReviewService caseReviewService;
	private AssessmentService assessmentService;
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		doctorAccessService = mock(DoctorAccessService.class);
		caseListService = mock(CaseListService.class);
		beneficiaryDetailsService = mock(BeneficiaryDetailsService.class);
		caseDocumentService = mock(CaseDocumentService.class);
		caseReviewService = mock(CaseReviewService.class);
		assessmentService = mock(AssessmentService.class);
		mockMvc = MockMvcBuilders.standaloneSetup(new ClinicalAssessmentController(doctorAccessService, caseListService,
				beneficiaryDetailsService, caseDocumentService, caseReviewService,
				assessmentService))
				.setControllerAdvice(new GlobalExceptionHandler()).build();
	}

	@Test
	void campsOfDoctorAre200WithData() throws Exception {
		when(doctorAccessService.linkedCamps(2539)).thenReturn(List.of(new CampResponse(409, "Stop TB Camp 409")));

		mockMvc.perform(get("/clinicalAssessment/camps").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
				.andExpect(jsonPath("$.data[0].vanID").value(409))
				.andExpect(jsonPath("$.data[0].vanName").value("Stop TB Camp 409"))
				.andExpect(jsonPath("$.timestamp").exists());
	}

	@Test
	void notADoctorIs403WithMessage() throws Exception {
		when(doctorAccessService.linkedCamps(2526)).thenThrow(new ForbiddenException("Access is only for doctors"));

		mockMvc.perform(get("/clinicalAssessment/camps").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2526))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.status").value(403)).andExpect(jsonPath("$.error").value("Forbidden"))
				.andExpect(jsonPath("$.message").value("Access is only for doctors"))
				.andExpect(jsonPath("$.path").value("/clinicalAssessment/camps"));
	}

	@Test
	void unexpectedErrorIs500WithoutInternalDetails() throws Exception {
		when(doctorAccessService.linkedCamps(2539)).thenThrow(new IllegalStateException("db down"));

		mockMvc.perform(get("/clinicalAssessment/camps").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isInternalServerError()).andExpect(jsonPath("$.status").value(500))
				.andExpect(jsonPath("$.message").value("Something went wrong. Please try again."));
	}

	@Test
	void countsForOneCamp() throws Exception {
		when(caseListService.counts(2539, 409, null)).thenReturn(new CaseCountsResponse(49, 41, 38, 3, 2, 1, 8, 0));

		mockMvc.perform(get("/clinicalAssessment/counts").param("vanID", "409")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(49))
				.andExpect(jsonPath("$.data.pendingInitial").value(38))
				.andExpect(jsonPath("$.data.inReview").value(1));
	}

	@Test
	void countsForTheAiInvalidTab() throws Exception {
		when(caseListService.counts(2539, null, true)).thenReturn(new CaseCountsResponse(5, 4, 4, 0, 0, 0, 1, 0));

		mockMvc.perform(get("/clinicalAssessment/counts").param("aiInvalidCxr", "true")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(5))
				.andExpect(jsonPath("$.data.pendingInitial").value(4));
	}

	@Test
	void countsForCampNotLinkedIs403() throws Exception {
		when(caseListService.counts(2539, 999, null)).thenThrow(new ForbiddenException("This camp is not linked to you."));

		mockMvc.perform(get("/clinicalAssessment/counts").param("vanID", "999")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value("This camp is not linked to you."));
	}

	@Test
	void countsWithNonNumericVanIDIs400() throws Exception {
		mockMvc.perform(get("/clinicalAssessment/counts").param("vanID", "abc")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid value for vanID."));
	}

	@Test
	void listReturnsPage() throws Exception {
		when(caseListService.list(eq(2539), any(), any())).thenReturn(new CaseListResponse(List.of(), 0, 20, 0));

		mockMvc.perform(post("/clinicalAssessment/list").contentType(MediaType.APPLICATION_JSON)
				.content("{\"tab\":\"PENDING\",\"type\":\"INITIAL\"}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.size").value(20))
				.andExpect(jsonPath("$.data.cases").isArray());
		verify(caseListService).list(eq(2539),
				eq(new CaseListRequest(CaseTab.PENDING, CaseType.INITIAL, null, null, null, null,
						null, null)), any());
	}

	@Test
	void listWithoutTabOrWithBadSizeIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/list").contentType(MediaType.APPLICATION_JSON)
				.content("{\"size\":500}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.message").value(
						"size must be between 1 and 100. tab is required (PENDING, COMPLETED or REFER_HC)."));
		verify(caseListService, never()).list(any(), any(), any());
	}

	@Test
	void listWithUnknownTabIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/list").contentType(MediaType.APPLICATION_JSON)
				.content("{\"tab\":\"ALL\"}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid request body."));
	}

	@Test
	void beneficiaryDetailsOfCase() throws Exception {
		when(beneficiaryDetailsService.details(eq(2539), eq(7L), isNull(), any())).thenReturn(
				new BeneficiaryDetailsResponse(7L, 5L, true, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(),
						List.of(), List.of(), List.of(), List.of()));

		mockMvc.perform(get("/clinicalAssessment/case/7/beneficiary")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.caseID").value(7))
				.andExpect(jsonPath("$.data.visitCode").value(5))
				.andExpect(jsonPath("$.data.draftEditable").value(true))
				.andExpect(jsonPath("$.data.screenings").isArray());
	}

	@Test
	void beneficiaryDetailsOfOneVisit() throws Exception {
		when(beneficiaryDetailsService.details(eq(2539), eq(7L), eq(9050471001L), any())).thenReturn(
				new BeneficiaryDetailsResponse(7L, 9050471001L, false, List.of(), null, List.of(), List.of(), List.of(), List.of(),
						List.of(), List.of(), List.of(), List.of(), List.of()));

		mockMvc.perform(get("/clinicalAssessment/case/7/beneficiary").param("visitCode", "9050471001")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.visitCode").value(9050471001L));
	}

	@Test
	void beneficiaryDetailsOfUnknownVisitIs404() throws Exception {
		when(beneficiaryDetailsService.details(eq(2539), eq(7L), eq(123L), any()))
				.thenThrow(new NotFoundException("Visit not found for this beneficiary."));

		mockMvc.perform(get("/clinicalAssessment/case/7/beneficiary").param("visitCode", "123")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("Visit not found for this beneficiary."));
	}

	@Test
	void beneficiaryDetailsOfOtherCampIs404() throws Exception {
		when(beneficiaryDetailsService.details(eq(2539), eq(8L), any(), any())).thenThrow(new NotFoundException("Case not found."));

		mockMvc.perform(get("/clinicalAssessment/case/8/beneficiary")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Case not found."));
	}

	@Test
	void beneficiaryDetailsWithBadCaseIdIs400() throws Exception {
		mockMvc.perform(get("/clinicalAssessment/case/abc/beneficiary")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid value for caseID."));
	}

	@Test
	void documentLink() throws Exception {
		when(caseDocumentService.link(2539, 7L, 31L)).thenReturn(new DocumentDownloadResponse(31L, "CAD",
				"application/pdf", "CAD.pdf", "https://bucket.s3.amazonaws.com/x?sig", 300));

		mockMvc.perform(get("/clinicalAssessment/case/7/documents/31")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.documentType").value("CAD"))
				.andExpect(jsonPath("$.data.expiresInSeconds").value(300));
	}

	@Test
	void reviewTakenByAnotherDoctorIs409() throws Exception {
		when(caseReviewService.review(eq(2539), eq(7L), any()))
				.thenThrow(new ConflictException("In review by Dr Kilo until 27 Nov 2026, 09:00 AM."));

		mockMvc.perform(post("/clinicalAssessment/case/7/review")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409))
				.andExpect(jsonPath("$.message").value("In review by Dr Kilo until 27 Nov 2026, 09:00 AM."));
	}

	@Test
	void previousAssessmentsAreAList() throws Exception {
		when(caseReviewService.previousAssessments(2539, 7L, null)).thenReturn(List.of());

		mockMvc.perform(get("/clinicalAssessment/case/7/assessments")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
	}

	@Test
	void assessmentsOfOneVisit() throws Exception {
		when(caseReviewService.previousAssessments(2539, 7L, 9050471001L)).thenReturn(List.of());

		mockMvc.perform(get("/clinicalAssessment/case/7/assessments").param("visitCode", "9050471001")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
	}

	@Test
	void draftOrSubmitWithoutVisitCodeIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/draft").contentType(MediaType.APPLICATION_JSON)
				.content("{\"clinicalNotes\":\"half\"}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("visitCode is required."));
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").contentType(MediaType.APPLICATION_JSON)
				.content("{}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("visitCode is required."));
		verify(assessmentService, never()).saveDraft(any(), any(), any(), any());
		verify(assessmentService, never()).submit(any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void unknownSubConditionOrTooLongOtherNonRespiratoryIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":1,\"outcome\":\"EPTB\",\"outcomeSubConditions\":[\"EPTB_LIVER\"]}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid request body."));
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/draft").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":1,\"otherNonRespiratoryCondition\":\"" + "x".repeat(1001) + "\"}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Other non-respiratory condition can be at most 1000 characters."));
		verify(assessmentService, never()).saveDraft(any(), any(), any(), any());
		verify(assessmentService, never()).submit(any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void tooLongOtherSitesTextIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/draft").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":1,\"abnormalityLocationOtherSites\":\"" + "x".repeat(6001) + "\"}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("abnormalityLocationOtherSites can be at most 6000 characters."));
		verify(assessmentService, never()).saveDraft(any(), any(), any(), any());
	}

	@Test
	void cxrCodesAsAnArrayOrTooLongOtherFindingsIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":1,\"cxrInterpretationCategories\":[\"LUNG_OPACITIES\"]}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid request body."));
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/draft").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":1,\"cxrOtherFindings\":\"" + "x".repeat(1001) + "\"}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Other findings can be at most 1000 characters."));
		verify(assessmentService, never()).saveDraft(any(), any(), any(), any());
		verify(assessmentService, never()).submit(any(), any(), any(), anyBoolean(), any());
	}

	@Test
	void submitReturnsNewStatusAndRetests() throws Exception {
		when(assessmentService.submit(eq(2539), eq(7L), any(), eq(false), any())).thenReturn(
				new SubmitResponse(7L, 55L, 1, 9050471001L, null, CaseStatus.PENDING_RE_REVIEW, List.of(RetestTestType.XRAY, RetestTestType.NAAT)));

		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":9050471001,\"assessmentDate\":\"2026-11-26\",\"cxrQualityAdequate\":true,"
						+ "\"outcome\":\"INCONCLUSIVE\","
						+ "\"advice\":[\"REPEAT_CXR\",\"NAAT\"]}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.message").value("Assessment submitted"))
				.andExpect(jsonPath("$.data.status").value("PENDING_RE_REVIEW"))
				.andExpect(jsonPath("$.data.retestRequests[1]").value("NAAT"));
	}

	@Test
	void submitPassesFromCxrAssessment() throws Exception {
		when(assessmentService.submit(eq(2539), eq(7L), any(), eq(true), any())).thenReturn(
				new SubmitResponse(7L, 55L, 1, 9050471001L, "XRAY-ORDER-1", CaseStatus.COMPLETED, List.of()));

		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").param("fromCXRAssessment", "true")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":9050471001,\"xrayExternalOrderID\":\"XRAY-ORDER-1\",\"outcome\":\"NORMAL\"}")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMPLETED"));
	}

	@Test
	void submitRuleBrokenIs400AndUnknownAdviceIs400() throws Exception {
		when(assessmentService.submit(eq(2539), eq(7L), any(), eq(false), any()))
				.thenThrow(new BadRequestException("Assessment outcome is required."));

		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/submit").contentType(MediaType.APPLICATION_JSON)
				.content("{\"visitCode\":9050471001}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Assessment outcome is required."));
		mockMvc.perform(post("/clinicalAssessment/case/7/assessment/draft").contentType(MediaType.APPLICATION_JSON)
				.content("{\"advice\":[\"XRAY_AGAIN\"]}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Invalid request body."));
	}

	@Test
	void wrongMethodIs405() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/camps").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2539))
				.andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.status").value(405));
	}
}
