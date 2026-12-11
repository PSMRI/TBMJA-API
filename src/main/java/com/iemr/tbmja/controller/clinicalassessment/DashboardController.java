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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardRequest;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardResponse;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.VillageResponse;
import com.iemr.tbmja.dto.common.ApiResponse;
import com.iemr.tbmja.service.clinicalassessment.DashboardService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * Dashboard tab of the Clinical Specialist web module (PRD 1 "Dashboard: Clinical Assessment Indicators").
 * Errors are turned into responses by {@link com.iemr.tbmja.exception.GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/clinicalAssessment/dashboard")
@Tag(name = "Clinical Assessment Dashboard", description = "Clinical assessment indicators of the doctor's camps")
public class DashboardController {

	private final DashboardService dashboardService;

	public DashboardController(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@PostMapping
	@Operation(summary = "Clinical assessment indicators", description = "Indicators 1-4 and 6-8 of PRD 1 for a "
			+ "period, the doctor's camps (or one camp) and an optional village, with sex / age / pregnancy "
			+ "breakdowns. 400 for missing or reversed dates, 403 if vanID is not linked to the doctor.")
	public ResponseEntity<ApiResponse<DashboardResponse>> dashboard(
			@RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
			@Valid @RequestBody DashboardRequest request) {
		return ResponseEntity.ok(ApiResponse.success(dashboardService.dashboard(userID, request)));
	}

	@GetMapping("/villages")
	@Operation(summary = "Villages for the dashboard filter", description = "Villages of the people listed in the "
			+ "doctor's camps, or in one camp with vanID. 403 if vanID is not linked to the doctor.")
	public ResponseEntity<ApiResponse<List<VillageResponse>>> villages(
			@RequestAttribute(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE) Integer userID,
			@RequestParam(required = false) Integer vanID) {
		return ResponseEntity.ok(ApiResponse.success(dashboardService.villages(userID, vanID)));
	}
}
