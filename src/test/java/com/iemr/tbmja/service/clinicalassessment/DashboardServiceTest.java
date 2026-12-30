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
import com.iemr.tbmja.dto.clinicalassessment.dashboard.Indicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.OutcomeIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.SeverityGradeIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.CxrAbnormalityIndicator;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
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
		return new DashboardAssessmentRow(caseID, visitNo, outcome, naat, repeatCxr, false, false, false, null, null);
	}

	/** A new-form assessment with its CXR categories (JSON text as saved) and severity grade. */
	private static DashboardAssessmentRow xray(long caseID, int visitNo, AssessmentOutcome outcome, String categories,
			String severityGrade) {
		return new DashboardAssessmentRow(caseID, visitNo, outcome, false, false, false, false, false, categories,
				severityGrade);
	}

	private static DashboardCaseRow person(long caseID, String gender, LocalDate dob) {
		return row(caseID, CaseStatus.COMPLETED, null, IN_PERIOD, gender, dob, false);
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

		// CXR Assessment result (the old outcomes): the latest per case (case 1 is Suggestive, not Inconclusive).
		assertEquals(1, oldResult(r, AssessmentOutcome.SUGGESTIVE_OF_TB));
		assertEquals(1, oldResult(r, AssessmentOutcome.INCONCLUSIVE));
		assertEquals(1, oldResult(r, AssessmentOutcome.NORMAL));
		assertEquals(0, oldResult(r, AssessmentOutcome.NOT_SUGGESTIVE_OF_TB));
		assertEquals(33.3, r.getCxrAssessmentResults().get(1).getCases().getTotal().getPercent());
		// 6. The outcome indicator shows only the 7 new outcomes, and none was given here.
		assertEquals(DashboardService.NEW_OUTCOMES.size(), r.getOutcomes().size());
		assertEquals(0, newOutcome(r, AssessmentOutcome.PULMONARY_TB));

		// 8. Advice from any assessment of the period: NAAT (case 1), repeat X-ray (case 3).
		assertEquals(2, r.getAnyAdvice().getTotal().getN());
		assertEquals(66.7, r.getAnyAdvice().getTotal().getPercent());
		assertEquals(1, r.getAdvice().get(AssessmentAdvice.NAAT.ordinal()).getCases().getTotal().getN());
		assertEquals(1, r.getAdvice().get(AssessmentAdvice.REPEAT_CXR.ordinal()).getCases().getTotal().getN());
	}

	private static long oldResult(DashboardResponse r, AssessmentOutcome outcome) {
		OutcomeIndicator indicator = r.getCxrAssessmentResults().get(DashboardService.OLD_OUTCOMES.indexOf(outcome));
		assertEquals(outcome, indicator.getOutcome());
		return indicator.getCases().getTotal().getN();
	}

	private static long newOutcome(DashboardResponse r, AssessmentOutcome outcome) {
		OutcomeIndicator indicator = r.getOutcomes().get(DashboardService.NEW_OUTCOMES.indexOf(outcome));
		assertEquals(outcome, indicator.getOutcome());
		return indicator.getCases().getTotal().getN();
	}

	private static Indicator abnormality(DashboardResponse r, CxrInterpretationCategory category) {
		CxrAbnormalityIndicator indicator = r.getCxrAbnormalities().get(category.ordinal());
		assertEquals(category, indicator.getCategory());
		return indicator.getCases();
	}

	@Test
	void newOutcomesComeFromTheLatestAssessmentWithOneAndOldOnesHaveTheirOwnIndicator() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(1990, 1, 1)),
				person(2, "Male", LocalDate.of(1990, 1, 1))));
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(
				// case 1: Pulmonary TB, then a CXR Assessment (old form) that must not hide it
				assessment(1, 1, AssessmentOutcome.PULMONARY_TB, false, false),
				assessment(1, 2, AssessmentOutcome.SUGGESTIVE_OF_TB, false, false),
				// case 2: EPTB, then Further evaluation: the latest new outcome counts
				assessment(2, 1, AssessmentOutcome.EPTB, false, false),
				assessment(2, 2, AssessmentOutcome.FURTHER_EVALUATION_REQUIRED, false, false)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(1, newOutcome(r, AssessmentOutcome.PULMONARY_TB));
		assertEquals(1, newOutcome(r, AssessmentOutcome.FURTHER_EVALUATION_REQUIRED));
		assertEquals(0, newOutcome(r, AssessmentOutcome.EPTB));
		assertEquals(50.0, r.getOutcomes().get(1).getCases().getTotal().getPercent(), "out of cases with a new outcome");
		assertNull(r.getOutcomes().get(1).getCases().getBreakdown().getPregnant(), "sex and age only");
		assertEquals(1, oldResult(r, AssessmentOutcome.SUGGESTIVE_OF_TB));
		assertEquals(100.0, r.getCxrAssessmentResults().get(1).getCases().getTotal().getPercent());
		assertEquals(2, r.getAssessed().getTotal().getN());
	}

	@Test
	void xrayAbnormalitiesCountEachCaseOncePerCategoryFromItsLatestAssessmentWithCategories() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(1990, 1, 1)),
				person(2, "Male", LocalDate.of(2020, 1, 1)), person(3, "Male", LocalDate.of(1990, 1, 1))));
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(
				// case 1: first Lung opacities, then the re-review chose Cavitary lesions: only the latest counts
				xray(1, 1, AssessmentOutcome.FURTHER_EVALUATION_REQUIRED, "[\"LUNG_OPACITIES\"]", null),
				xray(1, 2, AssessmentOutcome.PULMONARY_TB, "[\"CAVITARY_LESIONS\",\"PRESUMPTIVE_LUNG_CANCER\"]", null),
				// case 1 again: a later CXR Assessment without categories does not hide them
				assessment(1, 3, AssessmentOutcome.NORMAL, false, false),
				// case 2 (a child of 6): Cavitary lesions and Other findings
				xray(2, 1, AssessmentOutcome.EPTB, "[\"CAVITARY_LESIONS\",\"OTHER_FINDINGS\"]", null),
				// case 3: unreadable text (old test data) is skipped, not an error
				xray(3, 1, AssessmentOutcome.EPTB, "not json", null)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(CxrInterpretationCategory.values().length, r.getCxrAbnormalities().size());
		assertEquals(0, abnormality(r, CxrInterpretationCategory.LUNG_OPACITIES).getTotal().getN());
		Indicator cavitary = abnormality(r, CxrInterpretationCategory.CAVITARY_LESIONS);
		assertEquals(2, cavitary.getTotal().getN());
		assertEquals(100.0, cavitary.getTotal().getPercent(), "out of the 2 cases with categories");
		assertEquals(1, cavitary.getBreakdown().getChildren().getN());
		assertEquals(1, cavitary.getBreakdown().getFemale().getN());
		assertNull(cavitary.getBreakdown().getPregnant());
		assertEquals(1, abnormality(r, CxrInterpretationCategory.PRESUMPTIVE_LUNG_CANCER).getTotal().getN(),
				"presumptive lung cancer has its own row");
		assertEquals(1, abnormality(r, CxrInterpretationCategory.OTHER_FINDINGS).getTotal().getN());
		assertEquals(50.0, abnormality(r, CxrInterpretationCategory.OTHER_FINDINGS).getTotal().getPercent());
	}

	@Test
	void severityGradesAsEnteredIgnoringCapitalsAndSpacesMostCasesFirst() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(1990, 1, 1)),
				person(2, "Male", LocalDate.of(1990, 1, 1)), person(3, "Male", LocalDate.of(1950, 1, 1)),
				person(4, "Male", LocalDate.of(1990, 1, 1))));
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(
				xray(1, 1, AssessmentOutcome.PULMONARY_TB, null, "Moderate"),
				xray(2, 1, AssessmentOutcome.PULMONARY_TB, null, " moderate "),
				xray(3, 1, AssessmentOutcome.PULMONARY_TB, null, "Mild  to moderate"),
				// case 4: a blank grade is not counted; its earlier grade is
				xray(4, 1, AssessmentOutcome.PULMONARY_TB, null, "Severe"),
				xray(4, 2, AssessmentOutcome.PULMONARY_TB, null, " ")));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		List<SeverityGradeIndicator> grades = r.getSeverityGrades();
		assertEquals(3, grades.size());
		assertEquals("Moderate", grades.get(0).getGrade(), "shown as first entered");
		assertEquals(2, grades.get(0).getCases().getTotal().getN());
		assertEquals(50.0, grades.get(0).getCases().getTotal().getPercent(), "out of the 4 cases with a grade");
		assertEquals("Mild to moderate", grades.get(1).getGrade(), "then by grade");
		assertEquals(1, grades.get(1).getCases().getBreakdown().getElderly().getN());
		assertEquals("Severe", grades.get(2).getGrade());
	}

	@Test
	void adviceNoneHasItsRowButIsNotAnAdvice() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(1990, 1, 1)),
				person(2, "Male", LocalDate.of(1990, 1, 1))));
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(
				new DashboardAssessmentRow(1L, 1, AssessmentOutcome.PULMONARY_TB, false, false, false, false, true,
						null, null),
				assessment(2, 1, AssessmentOutcome.EPTB, true, false)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(1, r.getAdvice().get(AssessmentAdvice.NONE.ordinal()).getCases().getTotal().getN());
		assertEquals(AssessmentAdvice.NONE, r.getAdvice().get(AssessmentAdvice.NONE.ordinal()).getAdvice());
		assertEquals(1, r.getAnyAdvice().getTotal().getN(), "only case 2 got an advice");
	}

	@Test
	void anAssessmentWithoutOutcomeIsAssessedButInNoOutcomeIndicator() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(1990, 1, 1))));
		// an inadequate X-ray is submitted without an outcome
		when(repo.findSubmittedAssessments(any())).thenReturn(List.of(assessment(1, 1, null, false, false)));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(1, r.getAssessed().getTotal().getN());
		assertEquals(0, newOutcome(r, AssessmentOutcome.PULMONARY_TB));
		assertEquals(0, oldResult(r, AssessmentOutcome.INCONCLUSIVE));
	}

	@Test
	void underThreeHasItsOwnAgeGroup() {
		when(repo.findCases(any())).thenReturn(List.of(person(1, "Female", LocalDate.of(2025, 1, 1)),
				person(2, "Male", LocalDate.of(2020, 1, 1))));

		DashboardResponse r = service.dashboard(DOCTOR, new DashboardRequest(FROM, TO, null, null));

		assertEquals(1, r.getReferred().getBreakdown().getUnderThree().getN());
		assertEquals(1, r.getReferred().getBreakdown().getChildren().getN());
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
		assertEquals(AgeGroup.UNDER_THREE, DashboardService.ageGroup(LocalDate.of(2023, 11, 11), day), "2 years old");
		assertEquals(AgeGroup.CHILD, DashboardService.ageGroup(LocalDate.of(2023, 11, 10), day), "3 today");
		assertEquals(AgeGroup.CHILD, DashboardService.ageGroup(LocalDate.of(2011, 11, 11), day), "14 years old");
		assertEquals(AgeGroup.ADULT, DashboardService.ageGroup(LocalDate.of(2011, 11, 10), day), "15 today");
		assertEquals(AgeGroup.ELDERLY, DashboardService.ageGroup(LocalDate.of(1966, 11, 10), day), "60 today");
		assertEquals(AgeGroup.UNKNOWN, DashboardService.ageGroup(null, day));
	}
}
