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

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionResponse;
import com.iemr.tbmja.dto.clinicalassessment.annotation.AnnotationVersionSummary;
import com.iemr.tbmja.exception.GlobalExceptionHandler;
import com.iemr.tbmja.service.clinicalassessment.CxrAnnotationService;
import com.iemr.tbmja.utils.JwtUserIdValidationFilter;

class CxrAnnotationControllerTest {

	private static final String PATH = "/clinicalAssessment/case/1/cxr/54/annotations";

	private CxrAnnotationService service;
	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		service = mock(CxrAnnotationService.class);
		mockMvc = MockMvcBuilders.standaloneSetup(new CxrAnnotationController(service))
				.setControllerAdvice(new GlobalExceptionHandler()).build();
	}

	@Test
	void savingIsNotAnAnnotationApi() throws Exception {
		mockMvc.perform(put(PATH)
				.requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isMethodNotAllowed());
	}

	@Test
	void latestAndHistory() throws Exception {
		when(service.latest(2541, 1L, 54L))
				.thenReturn(new AnnotationVersionResponse(1L, 54L, null, null, null, null, null, List.of()));
		when(service.versions(2541, 1L, 54L)).thenReturn(List.of(new AnnotationVersionSummary(2, 55L, 1L, 1,
				"Asha Sharma", LocalDateTime.of(2026, 11, 30, 15, 0), "second lesion", 3)));

		mockMvc.perform(get(PATH).requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data.imageID").value(54))
				.andExpect(jsonPath("$.data.annotations").isEmpty());
		mockMvc.perform(get(PATH + "/versions").requestAttr(JwtUserIdValidationFilter.USER_ID_ATTRIBUTE, 2541))
				.andExpect(status().isOk()).andExpect(jsonPath("$.data[0].versionNo").value(2))
				.andExpect(jsonPath("$.data[0].annotationCount").value(3))
				.andExpect(jsonPath("$.data[0].assessmentID").value(55));
	}
}
