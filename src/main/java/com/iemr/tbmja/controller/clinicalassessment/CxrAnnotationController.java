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

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionSummary;
import com.iemr.tbmja.dto.common.ApiResponse;
import com.iemr.tbmja.service.clinicalassessment.CxrAnnotationService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Read-only views of the doctor's markings on an X-ray image (PRD 2 FR-40 to FR-42, FR-44). The markings are saved
 * with the assessment's Save Draft and Submit; each submitted assessment's markings are one version of the image,
 * and only submitted versions are shown here. {@code imageID} is the X-ray document's ID; {@code caseID} only decides
 * who may see. Errors are turned into responses by {@link com.iemr.tbmja.exception.GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/clinicalAssessment/case/{caseID}/cxr/{imageID}/annotations")
@Tag(name = "Clinical Assessment X-ray Annotations", description = "Versions of the doctor's markings on an X-ray")
public class CxrAnnotationController {

	private final CxrAnnotationService annotationService;

	public CxrAnnotationController(CxrAnnotationService annotationService) {
		this.annotationService = annotationService;
	}

	@GetMapping
	@Operation(summary = "The newest submitted version", description = "versionNo null and no markings when no "
			+ "assessment has submitted markings on the image yet. 404 for a case or image the doctor cannot see.")
	public ResponseEntity<ApiResponse<AnnotationVersionResponse>> latest(
			@RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
			@PathVariable Long caseID, @PathVariable Long imageID) {
		return ResponseEntity.ok(ApiResponse.success(annotationService.latest(userID, caseID, imageID)));
	}

	@GetMapping("/versions")
	@Operation(summary = "Version history", description = "Every submitted version of the image, newest first: number, "
			+ "assessment, visit, doctor, time, note and number of markings. 404 for a case or image the doctor cannot see.")
	public ResponseEntity<ApiResponse<List<AnnotationVersionSummary>>> versions(
			@RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
			@PathVariable Long caseID, @PathVariable Long imageID) {
		return ResponseEntity.ok(ApiResponse.success(annotationService.versions(userID, caseID, imageID)));
	}

	@GetMapping("/versions/{versionNo}")
	@Operation(summary = "One version with its markings", description = "404 when the version does not exist, or for "
			+ "a case or image the doctor cannot see.")
	public ResponseEntity<ApiResponse<AnnotationVersionResponse>> version(
			@RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
			@PathVariable Long caseID, @PathVariable Long imageID, @PathVariable Integer versionNo) {
		return ResponseEntity.ok(ApiResponse.success(annotationService.version(userID, caseID, imageID, versionNo)));
	}
}
