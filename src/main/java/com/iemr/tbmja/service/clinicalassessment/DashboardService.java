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
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardAssessmentRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardCaseRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardFilter;
import com.iemr.tbmja.data.enums.AgeGroup;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.SexGroup;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.AdviceIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.CxrReviewIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardRequest;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardResponse;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.OutcomeIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.VillageResponse;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DashboardRepo;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardPerson;

/**
 * The doctor's dashboard (PRD 1 "Dashboard: Clinical Assessment Indicators"), for the doctor's camps only.
 * <p>
 * Which date puts a case in the period:
 * <ul>
 * <li>indicators 1, 3, 4 (referred, pending): the date the case was listed;</li>
 * <li>indicators 2, 6, 8 (assessed, outcome, advice): the date an assessment was submitted;</li>
 * <li>indicator 7 (X-ray images): the date the image was saved.</li>
 * </ul>
 * Withdrawn cases are left out. Age is taken at the date the case was listed. Pregnant: the screening the case
 * was listed from has the key population answer "Pregnancy".
 */
@Service
public class DashboardService {

	static final String DATES_IN_WRONG_ORDER = "fromDate cannot be after toDate.";

	private final DoctorAccessService doctorAccessService;
	private final DashboardRepo dashboardRepo;

	public DashboardService(DoctorAccessService doctorAccessService, DashboardRepo dashboardRepo) {
		this.doctorAccessService = doctorAccessService;
		this.dashboardRepo = dashboardRepo;
	}

	/** All indicators for the period, the doctor's camps (or one of them) and an optional village. */
	public DashboardResponse dashboard(Integer userID, DashboardRequest request) {
		if (request.getFromDate().isAfter(request.getToDate())) {
			throw new BadRequestException(DATES_IN_WRONG_ORDER);
		}
		List<Integer> camps = doctorAccessService.allowedCampIDs(userID, request.getVanID());

		// 1. Read the cases and the assessments of the period (nothing to read without camps).
		List<DashboardCaseRow> cases = List.of();
		List<DashboardAssessmentRow> assessments = List.of();
		if (!camps.isEmpty()) {
			DashboardFilter filter = new DashboardFilter(camps, request.getVillageID(),
					request.getFromDate().atStartOfDay(), request.getToDate().plusDays(1).atStartOfDay());
			cases = dashboardRepo.findCases(filter);
			assessments = dashboardRepo.findSubmittedAssessments(filter);
		}

		// 2. Indicators 1, 3, 4 and 7 come from the cases themselves.
		DashboardTally referred = new DashboardTally();
		DashboardTally pendingInitial = new DashboardTally();
		DashboardTally pendingReReview = new DashboardTally();
		long imagesAvailable = 0;
		long imagesReviewed = 0;
		Map<Long, DashboardPerson> personByCase = new HashMap<>();
		for (DashboardCaseRow row : cases) {
			DashboardPerson person = person(row);
			personByCase.put(row.getCaseID(), person);

			if (listedInPeriod(row, request)) {
				referred.add(person);
				if (isPendingInitial(row)) {
					pendingInitial.add(person);
				}
				if (isPendingReReview(row)) {
					pendingReReview.add(person);
				}
			}

			if (row.isCxrImageInPeriod()) {
				imagesAvailable++;
				if (row.isCxrReviewed()) {
					imagesReviewed++;
				}
			}
		}

		// 3. Per case: its latest assessment of the period, and every advice given in the period.
		Map<Long, DashboardAssessmentRow> latestByCase = new HashMap<>();
		Map<Long, Set<AssessmentAdvice>> adviceByCase = new HashMap<>();
		for (DashboardAssessmentRow assessment : assessments) {
			Long caseID = assessment.getCaseID();
			// A case missing from the cases read is outside the village filter.
			if (!personByCase.containsKey(caseID)) {
				continue;
			}
			DashboardAssessmentRow latest = latestByCase.get(caseID);
			if (latest == null || assessment.getVisitNo() > latest.getVisitNo()) {
				latestByCase.put(caseID, assessment);
			}
			adviceByCase.computeIfAbsent(caseID, k -> EnumSet.noneOf(AssessmentAdvice.class))
					.addAll(adviceOf(assessment));
		}

		// 4. Indicators 2 and 6: assessed cases and the outcome of their latest assessment.
		DashboardTally assessed = new DashboardTally();
		DashboardTally withOutcome = new DashboardTally();
		Map<AssessmentOutcome, DashboardTally> byOutcome = new EnumMap<>(AssessmentOutcome.class);
		for (AssessmentOutcome outcome : AssessmentOutcome.values()) {
			byOutcome.put(outcome, new DashboardTally());
		}
		for (DashboardAssessmentRow latest : latestByCase.values()) {
			DashboardPerson person = personByCase.get(latest.getCaseID());
			assessed.add(person);
			// A submit for an inadequate X-ray has no outcome.
			if (latest.getOutcome() != null) {
				withOutcome.add(person);
				byOutcome.get(latest.getOutcome()).add(person);
			}
		}

		// 5. Indicator 8: cases with each advice, and with at least one.
		DashboardTally anyAdvice = new DashboardTally();
		Map<AssessmentAdvice, DashboardTally> byAdvice = new EnumMap<>(AssessmentAdvice.class);
		for (AssessmentAdvice advice : AssessmentAdvice.values()) {
			byAdvice.put(advice, new DashboardTally());
		}
		for (Map.Entry<Long, Set<AssessmentAdvice>> entry : adviceByCase.entrySet()) {
			if (entry.getValue().isEmpty()) {
				continue;
			}
			DashboardPerson person = personByCase.get(entry.getKey());
			anyAdvice.add(person);
			for (AssessmentAdvice advice : entry.getValue()) {
				byAdvice.get(advice).add(person);
			}
		}

		// 6. Build the response. Percents: assessed and advice out of referred, outcomes out of cases with one.
		List<OutcomeIndicator> outcomes = new ArrayList<>();
		for (AssessmentOutcome outcome : AssessmentOutcome.values()) {
			outcomes.add(new OutcomeIndicator(outcome, byOutcome.get(outcome).toIndicator(withOutcome, true)));
		}
		List<AdviceIndicator> advice = new ArrayList<>();
		for (AssessmentAdvice each : AssessmentAdvice.values()) {
			advice.add(new AdviceIndicator(each, byAdvice.get(each).toIndicator(referred, false)));
		}
		CxrReviewIndicator cxr = new CxrReviewIndicator(imagesAvailable,
				DashboardTally.count(imagesReviewed, imagesAvailable));

		return new DashboardResponse(request.getFromDate(), request.getToDate(), request.getVanID(),
				request.getVillageID(), referred.toIndicator(null, true), assessed.toIndicator(referred, true),
				pendingInitial.toIndicator(null, false), pendingReReview.toIndicator(null, false), outcomes, cxr,
				anyAdvice.toIndicator(referred, false), advice);
	}

	/** Villages of the people listed in the doctor's camps (or one of them), for the village filter. */
	public List<VillageResponse> villages(Integer userID, Integer vanID) {
		List<Integer> camps = doctorAccessService.allowedCampIDs(userID, vanID);
		if (camps.isEmpty()) {
			return List.of();
		}
		return dashboardRepo.findVillages(camps);
	}

	private static DashboardPerson person(DashboardCaseRow row) {
		LocalDate listedOn = row.getDateListed() == null ? null : row.getDateListed().toLocalDate();
		return new DashboardPerson(sexGroup(row.getGender()), ageGroup(row.getDateOfBirth(), listedOn),
				row.isPregnant());
	}

	/** Male, female or transgender from the registration's gender text; anything else is unknown. */
	static SexGroup sexGroup(String gender) {
		if (gender == null) {
			return SexGroup.UNKNOWN;
		}
		String value = gender.trim().toLowerCase(Locale.ROOT);
		if (value.equals("male") || value.equals("m")) {
			return SexGroup.MALE;
		}
		if (value.equals("female") || value.equals("f")) {
			return SexGroup.FEMALE;
		}
		if (value.startsWith("trans")) {
			return SexGroup.TRANSGENDER;
		}
		return SexGroup.UNKNOWN;
	}

	/** Child (under 15), adult (15 to 59) or elderly (60 and above) on the given day; unknown without a DOB. */
	static AgeGroup ageGroup(LocalDate dateOfBirth, LocalDate onDay) {
		if (onDay == null) {
			return AgeGroup.UNKNOWN;
		}
		Integer age = CaseListService.ageInYears(dateOfBirth, onDay);
		if (age == null) {
			return AgeGroup.UNKNOWN;
		}
		if (age < 15) {
			return AgeGroup.CHILD;
		}
		if (age < 60) {
			return AgeGroup.ADULT;
		}
		return AgeGroup.ELDERLY;
	}

	private static boolean listedInPeriod(DashboardCaseRow row, DashboardRequest request) {
		if (row.getDateListed() == null) {
			return false;
		}
		LocalDate listedOn = row.getDateListed().toLocalDate();
		return !listedOn.isBefore(request.getFromDate()) && !listedOn.isAfter(request.getToDate());
	}

	/** Waiting for the first assessment, including while a doctor has it in review. */
	private static boolean isPendingInitial(DashboardCaseRow row) {
		boolean inReviewFromInitial = row.getStatus() == CaseStatus.IN_REVIEW
				&& row.getStatusBeforeReview() == CaseStatus.PENDING_INITIAL;
		return row.getStatus() == CaseStatus.PENDING_INITIAL || inReviewFromInitial;
	}

	/** Waiting for re-review, including while a doctor has it in review. */
	private static boolean isPendingReReview(DashboardCaseRow row) {
		boolean inReviewFromReReview = row.getStatus() == CaseStatus.IN_REVIEW
				&& row.getStatusBeforeReview() == CaseStatus.PENDING_RE_REVIEW;
		return row.getStatus() == CaseStatus.PENDING_RE_REVIEW || inReviewFromReReview;
	}

	/** The advice ticked on one assessment. */
	private static Set<AssessmentAdvice> adviceOf(DashboardAssessmentRow assessment) {
		Set<AssessmentAdvice> advice = EnumSet.noneOf(AssessmentAdvice.class);
		if (assessment.isAdviceNaat()) {
			advice.add(AssessmentAdvice.NAAT);
		}
		if (assessment.isAdviceRepeatCxr()) {
			advice.add(AssessmentAdvice.REPEAT_CXR);
		}
		if (assessment.isAdviceReferHigherCentre()) {
			advice.add(AssessmentAdvice.REFER_HIGHER_CENTRE);
		}
		if (assessment.isAdviceOtherInvestigations()) {
			advice.add(AssessmentAdvice.OTHER_INVESTIGATIONS);
		}
		return advice;
	}
}
