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

import com.iemr.tbmja.dto.clinicalassessment.dashboard.VillageResponse;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.exception.GlobalExceptionHandler;
import com.iemr.tbmja.service.clinicalassessment.DashboardService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;

class DashboardControllerTest {

	private DashboardService dashboardService;
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		dashboardService = mock(DashboardService.class);
		mockMvc = MockMvcBuilders.standaloneSetup(new DashboardController(dashboardService))
				.setControllerAdvice(new GlobalExceptionHandler()).build();
	}

	@Test
	void dashboardWithoutDatesIs400() throws Exception {
		mockMvc.perform(post("/clinicalAssessment/dashboard").contentType(MediaType.APPLICATION_JSON)
				.content("{\"vanID\":409}").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("fromDate is required. toDate is required."));
		verify(dashboardService, never()).dashboard(any(), any());
	}

	@Test
	void villagesOfAnUnlinkedCampAre403() throws Exception {
		when(dashboardService.villages(2541, 999)).thenThrow(new ForbiddenException("This camp is not linked to you."));

		mockMvc.perform(get("/clinicalAssessment/dashboard/villages").param("vanID", "999")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isForbidden());
	}

	@Test
	void villagesAreListed() throws Exception {
		when(dashboardService.villages(2541, null)).thenReturn(List.of(new VillageResponse(77L, "Rampur")));

		mockMvc.perform(get("/clinicalAssessment/dashboard/villages")
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data[0].villageID").value(77))
				.andExpect(jsonPath("$.data[0].villageName").value("Rampur"));
	}
}
