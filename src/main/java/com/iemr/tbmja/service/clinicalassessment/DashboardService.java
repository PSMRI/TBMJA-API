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
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.iemr.tbmja.data.enums.AgeGroup;
import com.iemr.tbmja.data.enums.AssessmentAdvice;
import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.SexGroup;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.AdviceIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.CxrAbnormalityIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.CxrReviewIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardAssessmentRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardCaseRow;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardFilter;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardPerson;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardRequest;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardResponse;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.OutcomeIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.SeverityGradeIndicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.VillageResponse;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DashboardRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.CxrInterpretationJson;

/**
 * The doctor's dashboard (PRD 1 "Dashboard: Clinical Assessment Indicators"), for the doctor's camps only.
 * <p>
 * Which date puts a case in the period:
 * <ul>
 * <li>indicators 1, 3, 4 (referred, pending): the date the case was listed;</li>
 * <li>indicators 2, 6, 8 (assessed, outcome, advice), the CXR Assessment result, X-ray abnormalities and severity
 * grade: the date an assessment was submitted;</li>
 * <li>indicator 7 (X-ray images): the date the image was saved.</li>
 * </ul>
 * Withdrawn cases are left out. Age is taken at the date the case was listed (under 3, 3 to 14, 15 to 59, 60+).
 * Pregnant: the screening the case was listed from has the key population answer "Pregnancy".
 */
@Service
public class DashboardService {

	private static final Logger logger = LoggerFactory.getLogger(DashboardService.class);

	static final String DATES_IN_WRONG_ORDER = "fromDate cannot be after toDate.";

	/** the old form's outcomes, used by the CXR Assessment tab */
	static final List<AssessmentOutcome> OLD_OUTCOMES = List.of(AssessmentOutcome.NORMAL,
			AssessmentOutcome.SUGGESTIVE_OF_TB, AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, AssessmentOutcome.INCONCLUSIVE);

	/** the new form's outcomes (Assessment Outcome / Prognosis) */
	static final List<AssessmentOutcome> NEW_OUTCOMES = List.of(AssessmentOutcome.NO_SIGNIFICANT_ABNORMALITY,
			AssessmentOutcome.PULMONARY_TB, AssessmentOutcome.EPTB, AssessmentOutcome.PULMONARY_AND_EPTB,
			AssessmentOutcome.OTHER_RESPIRATORY, AssessmentOutcome.OTHER_NON_RESPIRATORY,
			AssessmentOutcome.FURTHER_EVALUATION_REQUIRED);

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

		// 3. Per case: its latest assessment of the period, and every advice given in the period. Each X-ray
		//    indicator takes the case's latest assessment that has that field, so a later assessment without it
		//    (e.g. a CXR Assessment on the old form) does not hide what an earlier one recorded.
		Map<Long, DashboardAssessmentRow> latestByCase = new HashMap<>();
		Map<Long, DashboardAssessmentRow> latestWithNewOutcome = new HashMap<>();
		Map<Long, DashboardAssessmentRow> latestWithOldOutcome = new HashMap<>();
		Map<Long, DashboardAssessmentRow> latestWithCategories = new HashMap<>();
		Map<Long, DashboardAssessmentRow> latestWithSeverity = new HashMap<>();
		Map<Long, Set<AssessmentAdvice>> adviceByCase = new HashMap<>();
		for (DashboardAssessmentRow assessment : assessments) {
			Long caseID = assessment.getCaseID();
			// A case missing from the cases read is outside the village filter.
			if (!personByCase.containsKey(caseID)) {
				continue;
			}
			keepLatest(latestByCase, assessment);
			// A submit for an inadequate X-ray has no outcome.
			AssessmentOutcome outcome = assessment.getOutcome();
			if (outcome != null && NEW_OUTCOMES.contains(outcome)) {
				keepLatest(latestWithNewOutcome, assessment);
			}
			if (outcome != null && OLD_OUTCOMES.contains(outcome)) {
				keepLatest(latestWithOldOutcome, assessment);
			}
			if (!categoriesOf(assessment).isEmpty()) {
				keepLatest(latestWithCategories, assessment);
			}
			if (severityKey(assessment.getSeverityGrade()) != null) {
				keepLatest(latestWithSeverity, assessment);
			}
			adviceByCase.computeIfAbsent(caseID, k -> EnumSet.noneOf(AssessmentAdvice.class))
					.addAll(adviceOf(assessment));
		}

		// 4. Indicator 2: assessed cases.
		DashboardTally assessed = new DashboardTally();
		for (DashboardAssessmentRow latest : latestByCase.values()) {
			assessed.add(personByCase.get(latest.getCaseID()));
		}

		// 5. Indicator 6 (the 7 new outcomes) and the CXR Assessment result (the old form's 4 outcomes).
		List<OutcomeIndicator> outcomes = outcomeIndicators(NEW_OUTCOMES, latestWithNewOutcome, personByCase);
		List<OutcomeIndicator> cxrAssessmentResults = outcomeIndicators(OLD_OUTCOMES, latestWithOldOutcome,
				personByCase);

		// 6. Chest X-ray abnormalities: a case counts once in each category it has.
		DashboardTally withCategories = new DashboardTally();
		Map<CxrInterpretationCategory, DashboardTally> byCategory = new EnumMap<>(CxrInterpretationCategory.class);
		for (CxrInterpretationCategory category : CxrInterpretationCategory.values()) {
			byCategory.put(category, new DashboardTally());
		}
		for (DashboardAssessmentRow latest : latestWithCategories.values()) {
			DashboardPerson person = personByCase.get(latest.getCaseID());
			withCategories.add(person);
			for (CxrInterpretationCategory category : categoriesOf(latest)) {
				byCategory.get(category).add(person);
			}
		}
		List<CxrAbnormalityIndicator> cxrAbnormalities = new ArrayList<>();
		for (CxrInterpretationCategory category : CxrInterpretationCategory.values()) {
			cxrAbnormalities.add(new CxrAbnormalityIndicator(category,
					byCategory.get(category).toIndicator(withCategories, false)));
		}

		// 7. Severity grade: grades that differ only in capitals or spaces count together.
		List<SeverityGradeIndicator> severityGrades = severityIndicators(latestWithSeverity, personByCase);

		// 8. Indicator 8: cases with each advice, and with at least one (None is not an advice).
		DashboardTally anyAdvice = new DashboardTally();
		Map<AssessmentAdvice, DashboardTally> byAdvice = new EnumMap<>(AssessmentAdvice.class);
		for (AssessmentAdvice advice : AssessmentAdvice.values()) {
			byAdvice.put(advice, new DashboardTally());
		}
		for (Map.Entry<Long, Set<AssessmentAdvice>> entry : adviceByCase.entrySet()) {
			DashboardPerson person = personByCase.get(entry.getKey());
			boolean gotAnAdvice = false;
			for (AssessmentAdvice advice : entry.getValue()) {
				byAdvice.get(advice).add(person);
				if (advice != AssessmentAdvice.NONE) {
					gotAnAdvice = true;
				}
			}
			if (gotAnAdvice) {
				anyAdvice.add(person);
			}
		}

		// 9. Build the response. Percents: assessed and advice out of referred.
		List<AdviceIndicator> advice = new ArrayList<>();
		for (AssessmentAdvice each : AssessmentAdvice.values()) {
			advice.add(new AdviceIndicator(each, byAdvice.get(each).toIndicator(referred, false)));
		}
		CxrReviewIndicator cxr = new CxrReviewIndicator(imagesAvailable,
				DashboardTally.count(imagesReviewed, imagesAvailable));

		return new DashboardResponse(request.getFromDate(), request.getToDate(), request.getVanID(),
				request.getVillageID(), referred.toIndicator(null, true), assessed.toIndicator(referred, true),
				pendingInitial.toIndicator(null, false), pendingReReview.toIndicator(null, false), outcomes,
				cxrAssessmentResults, cxrAbnormalities, severityGrades, cxr, anyAdvice.toIndicator(referred, false),
				advice);
	}

	/** Keeps the assessment when it is the case's first or a later visit than the one kept. */
	private static void keepLatest(Map<Long, DashboardAssessmentRow> latestByCase, DashboardAssessmentRow assessment) {
		DashboardAssessmentRow kept = latestByCase.get(assessment.getCaseID());
		if (kept == null || assessment.getVisitNo() > kept.getVisitNo()) {
			latestByCase.put(assessment.getCaseID(), assessment);
		}
	}

	/** One indicator per outcome, in the order given; percent of the cases counted. Sex and age only. */
	private static List<OutcomeIndicator> outcomeIndicators(List<AssessmentOutcome> shown,
			Map<Long, DashboardAssessmentRow> latestByCase, Map<Long, DashboardPerson> personByCase) {
		DashboardTally all = new DashboardTally();
		Map<AssessmentOutcome, DashboardTally> byOutcome = new EnumMap<>(AssessmentOutcome.class);
		for (AssessmentOutcome outcome : shown) {
			byOutcome.put(outcome, new DashboardTally());
		}
		for (DashboardAssessmentRow latest : latestByCase.values()) {
			DashboardPerson person = personByCase.get(latest.getCaseID());
			all.add(person);
			byOutcome.get(latest.getOutcome()).add(person);
		}
		List<OutcomeIndicator> indicators = new ArrayList<>();
		for (AssessmentOutcome outcome : shown) {
			indicators.add(new OutcomeIndicator(outcome, byOutcome.get(outcome).toIndicator(all, false)));
		}
		return indicators;
	}

	/** One indicator per severity grade, most cases first (then by grade); percent of cases with a grade. */
	private static List<SeverityGradeIndicator> severityIndicators(Map<Long, DashboardAssessmentRow> latestByCase,
			Map<Long, DashboardPerson> personByCase) {
		DashboardTally all = new DashboardTally();
		Map<String, String> gradeByKey = new HashMap<>();
		Map<String, DashboardTally> byKey = new HashMap<>();
		// Visit the cases in order, so a grade written in two ways is always shown the same way.
		List<Long> caseIDs = new ArrayList<>(latestByCase.keySet());
		Collections.sort(caseIDs);
		for (Long caseID : caseIDs) {
			DashboardAssessmentRow latest = latestByCase.get(caseID);
			String key = severityKey(latest.getSeverityGrade());
			DashboardPerson person = personByCase.get(caseID);
			all.add(person);
			gradeByKey.putIfAbsent(key, latest.getSeverityGrade().trim().replaceAll("\\s+", " "));
			byKey.computeIfAbsent(key, k -> new DashboardTally()).add(person);
		}
		List<String> keys = new ArrayList<>(byKey.keySet());
		keys.sort(Comparator.comparingLong((String key) -> byKey.get(key).total()).reversed()
				.thenComparing(Comparator.naturalOrder()));
		List<SeverityGradeIndicator> indicators = new ArrayList<>();
		for (String key : keys) {
			indicators.add(new SeverityGradeIndicator(gradeByKey.get(key), byKey.get(key).toIndicator(all, false)));
		}
		return indicators;
	}

	/** The grade with capitals and extra spaces ignored, so "Moderate " and "moderate" match; null when blank. */
	static String severityKey(String severityGrade) {
		if (severityGrade == null || severityGrade.isBlank()) {
			return null;
		}
		return severityGrade.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
	}

	/**
	 * The CXR interpretation categories of one assessment; empty when none. Text that cannot be read (only old test
	 * data, as the form checks it) is skipped rather than failing the dashboard.
	 */
	private static Set<CxrInterpretationCategory> categoriesOf(DashboardAssessmentRow assessment) {
		try {
			return CxrInterpretationJson.categories(assessment.getCxrInterpretationCategories());
		} catch (BadRequestException e) {
			logger.warn("Dashboard: CXR categories of case {} visit {} skipped: {}", assessment.getCaseID(),
					assessment.getVisitNo(), e.getMessage());
			return Set.of();
		}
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

	/** Under 3, child (3 to 14), adult (15 to 59) or elderly (60 and above) on the given day; unknown without a DOB. */
	static AgeGroup ageGroup(LocalDate dateOfBirth, LocalDate onDay) {
		if (onDay == null) {
			return AgeGroup.UNKNOWN;
		}
		Integer age = CaseListService.ageInYears(dateOfBirth, onDay);
		if (age == null) {
			return AgeGroup.UNKNOWN;
		}
		if (age < 3) {
			return AgeGroup.UNDER_THREE;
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
		if (assessment.isAdviceNone()) {
			advice.add(AssessmentAdvice.NONE);
		}
		return advice;
	}
}
