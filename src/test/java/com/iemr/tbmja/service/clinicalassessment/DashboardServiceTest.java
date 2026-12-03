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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardAssessmentRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardCaseRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardFilter;
import com.iemr.tbmja.data.enums.AgeGroup;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.SexGroup;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardRequest;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardResponse;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DashboardRepo;

class DashboardServiceTest {

	private static final int DOCTOR = 2541;
	private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
	private static final LocalDate TO = LocalDate.of(2026, 11, 30);
	private static final LocalDateTime IN_PERIOD = LocalDateTime.of(2026, 11, 10, 9, 0);
	private static final LocalDateTime BEFORE_PERIOD = LocalDateTime.of(2026, 10, 20, 9, 0);

	private DoctorAccessService doctorAccessService;
	private DashboardRepo repo;
	private DashboardService service;

	@BeforeEach
	void setUp() {
		doctorAccessService = mock(DoctorAccessService.class);
		repo = mock(DashboardRepo.class);
		service = new DashboardService(doctorAccessService, repo);
		when(doctorAccessService.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409, 410));
	}

	private static DashboardCaseRow row(long caseID, CaseStatus status, CaseStatus before, LocalDateTime listed,
			String gender, LocalDate dob, boolean pregnant) {
		return new DashboardCaseRow(caseID, status, before, listed, gender, dob, pregnant, false, false);
	}

	private static DashboardAssessmentRow assessment(long caseID, int visitNo, AssessmentOutcome outcome,
			boolean naat, boolean repeatCxr) {
		return new DashboardAssessmentRow(caseID, visitNo, outcome, naat, repeatCxr, false, false);
	}

	@Test
	void countsEachIndicatorWithBreakdowns() {
		when(repo.findCases(any())).thenReturn(List.of(
				// 1: woman 30, pregnant, listed in period, assessed twice (inconclusive, then suggestive)
				row(1, CaseStatus.COMPLETED, null, IN_PERIOD, "Female", LocalDate.of(1996, 1, 1), true),
				// 2: man 70, listed in period, waiting for first review (held in review)
				row(2, CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, IN_PERIOD, "Male", LocalDate.of(1956, 1, 1),
						false),
				// 3: boy 10, listed in period, waiting for re-review
				row(3, CaseStatus.PENDING_RE_REVIEW, null, IN_PERIOD, "M", LocalDate.of(2016, 5, 5), false),
				// 4: listed before the period, assessed in it; no DOB, unknown sex
				row(4, CaseStatus.COMPLETED, null, BEFORE_PERIOD, null, null, false)));
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(
				assessment(1, 1, AssessmentOutcome.INCONCLUSIVE, true, false),
				assessment(1, 2, AssessmentOutcome.SUGGESTIVE_OF_TB, false, false),
				assessment(3, 1, AssessmentOutcome.INCONCLUSIVE, false, true),
				assessment(4, 1, AssessmentOutcome.NORMAL, false, false)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		// 1. Referred: the three cases listed in the period.
		assertEquals(3, r.getReferred().getTotal().getN());
		assertNull(r.getReferred().getTotal().getPercent());
		assertEquals(1, r.getReferred().getBreakdown().getFemale().getN());
		assertEquals(2, r.getReferred().getBreakdown().getMale().getN());
		assertEquals(1, r.getReferred().getBreakdown().getChildren().getN());
		assertEquals(1, r.getReferred().getBreakdown().getAdults().getN());
		assertEquals(1, r.getReferred().getBreakdown().getElderly().getN());
		assertEquals(1, r.getReferred().getBreakdown().getPregnant().getN());

		// 2. Assessed: cases 1, 3 and 4 (case 4 was listed earlier), out of 3 referred.
		assertEquals(3, r.getAssessed().getTotal().getN());
		assertEquals(100.0, r.getAssessed().getTotal().getPercent());
		assertEquals(1, r.getAssessed().getBreakdown().getSexUnknown().getN());

		// 3 and 4. Pending.
		assertEquals(1, r.getPendingInitial().getTotal().getN(), "the case in review counts where it came from");
		assertEquals(1, r.getPendingReReview().getTotal().getN());
		assertNull(r.getPendingInitial().getBreakdown().getPregnant(), "no pregnancy breakdown for pending");

		// 6. Outcomes: the latest per case (case 1 is Suggestive, not Inconclusive).
		assertEquals(1, outcome(r, AssessmentOutcome.SUGGESTIVE_OF_TB));
		assertEquals(1, outcome(r, AssessmentOutcome.INCONCLUSIVE));
		assertEquals(1, outcome(r, AssessmentOutcome.NORMAL));
		assertEquals(0, outcome(r, AssessmentOutcome.NOT_SUGGESTIVE_OF_TB));
		assertEquals(33.3, r.getOutcomes().get(1).getCases().getTotal().getPercent());

		// 8. Advice from any assessment of the period: NAAT (case 1), repeat X-ray (case 3).
		assertEquals(2, r.getAnyAdvice().getTotal().getN());
		assertEquals(66.7, r.getAnyAdvice().getTotal().getPercent());
		assertEquals(1, r.getAdvice().get(AssessmentAdvice.NAAT.ordinal()).getCases().getTotal().getN());
		assertEquals(1, r.getAdvice().get(AssessmentAdvice.REPEAT_CXR.ordinal()).getCases().getTotal().getN());
	}

	private static long outcome(DashboardResponse r, AssessmentOutcome outcome) {
		return r.getOutcomes().get(outcome.ordinal()).getCases().getTotal().getN();
	}

	@Test
	void xrayImagesReviewedOutOfAvailable() {
		when(repo.findCases(any())).thenReturn(List.of(
				new DashboardCaseRow(1L, CaseStatus.COMPLETED, null, IN_PERIOD, "Female", null, false, true, true),
				new DashboardCaseRow(2L, CaseStatus.PENDING_INITIAL, null, IN_PERIOD, "Male", null, false, true, false),
				new DashboardCaseRow(3L, CaseStatus.PENDING_INITIAL, null, IN_PERIOD, "Male", null, false, false,
						false)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(2, r.getCxrImagesReviewed().getImagesAvailable());
		assertEquals(1, r.getCxrImagesReviewed().getReviewed().getN());
		assertEquals(50.0, r.getCxrImagesReviewed().getReviewed().getPercent());
	}

	@Test
	void periodCoversWholeDaysOfTheDoctorsCamps() {
		DashboardRequest request = new DashboardRequest(FROM, TO, null, 77L);

		service.dashboard(DOCTOR, request);

		ArgumentCaptor<DashboardFilter> filter = ArgumentCaptor.forClass(DashboardFilter.class);
		Mockito.verify(repo).findCases(filter.capture());
		assertEquals(List.of(409, 410), filter.getValue().getCamps());
		assertEquals(77L, filter.getValue().getVillageID());
		assertEquals(FROM.atStartOfDay(), filter.getValue().getFrom());
		assertEquals(LocalDate.of(2026, 12, 1).atStartOfDay(), filter.getValue().getToExclusive());
	}

	@Test
	void reversedDatesAre400() {
		BadRequestException e = assertThrows(BadRequestException.class,
				() -> service.dashboard(DOCTOR, new DashboardRequest(TO, FROM, null, null)));
		assertEquals(DashboardService.DATES_IN_WRONG_ORDER, e.getMessage());
		verifyNoInteractions(repo);
	}

	@Test
	void doctorWithoutCampsGetsZerosWithoutReading() {
		when(doctorAccessService.allowedCampIDs(DOCTOR, null)).thenReturn(List.of());

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(0, r.getReferred().getTotal().getN());
		assertNull(r.getAssessed().getTotal().getPercent(), "no percent out of 0");
		verifyNoInteractions(repo);
	}

	@Test
	void sexAndAgeGroups() {
		assertEquals(SexGroup.FEMALE, DashboardService.sexGroup(" FEMALE "));
		assertEquals(SexGroup.TRANSGENDER, DashboardService.sexGroup("Transgender"));
		assertEquals(SexGroup.UNKNOWN, DashboardService.sexGroup("Not stated"));
		LocalDate day = LocalDate.of(2026, 11, 10);
		assertEquals(AgeGroup.CHILD, DashboardService.ageGroup(LocalDate.of(2011, 11, 11), day), "14 years old");
		assertEquals(AgeGroup.ADULT, DashboardService.ageGroup(LocalDate.of(2011, 11, 10), day), "15 today");
		assertEquals(AgeGroup.ELDERLY, DashboardService.ageGroup(LocalDate.of(1966, 11, 10), day), "60 today");
		assertEquals(AgeGroup.UNKNOWN, DashboardService.ageGroup(null, day));
	}
}
