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
import java.time.LocalDateTime;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCardRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCountsRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseListFilter;
import com.iemr.tbmja.data.enums.CaseSort;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.SymptomIndicator;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.BeneficiaryCard;
import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseCard;
import com.iemr.tbmja.dto.clinicalassessment.CaseCountsResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseListRequest;
import com.iemr.tbmja.dto.clinicalassessment.CaseListResponse;
import com.iemr.tbmja.dto.clinicalassessment.InReviewInfo;
import com.iemr.tbmja.dto.clinicalassessment.Indicators;
import com.iemr.tbmja.repo.iemr.CaseListRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.AssessmentRules;

/**
 * The doctor's case list and tab counts. Only cases of the doctor's linked camps are
 * ever read: the camps come from {@link DoctorAccessService} on every call, never from the client.
 */
@Service
public class CaseListService {

	static final String PHONE_PLACEHOLDER = "9999999999";
	private static final Set<RetestStatus> OPEN_RETEST = EnumSet.of(RetestStatus.REQUESTED, RetestStatus.ORDERED);

	private final DoctorAccessService doctorAccessService;
	private final CaseListRepo caseListRepo;
	private final RetestRequestRepo retestRequestRepo;
	private final int defaultSize;
	private final int lockTimeoutMinutes;

	public CaseListService(DoctorAccessService doctorAccessService, CaseListRepo caseListRepo,
			RetestRequestRepo retestRequestRepo, @Value("${clinical-assessment.list.default-size:20}") int defaultSize,
			@Value("${clinical-assessment.case.lock.timeout-minutes:1440}") int lockTimeoutMinutes) {
		this.doctorAccessService = doctorAccessService;
		this.caseListRepo = caseListRepo;
		this.retestRequestRepo = retestRequestRepo;
		this.defaultSize = defaultSize;
		this.lockTimeoutMinutes = lockTimeoutMinutes;
	}

	/**
	 * Tab counts for all the caller's camps, or one of them.
	 *
	 * @param aiInvalidCxr true: the AI-invalid tab; false: the tab of the other rules; null: all cases
	 */
	public CaseCountsResponse counts(Integer userID, Integer vanID, Boolean aiInvalidCxr) {
		List<Integer> camps = doctorAccessService.allowedCampIDs(userID, vanID);
		if (camps.isEmpty()) {
			return new CaseCountsResponse(0, 0, 0, 0, 0, 0, 0, 0);
		}
		CaseCountsRow row = caseListRepo.countCases(camps, aiInvalidCxr);
		long pending = row.getPendingInitial() + row.getPendingReReview();
		long total = pending + row.getCompleted() + row.getReferHc();
		return new CaseCountsResponse(total, pending, row.getPendingInitial(), row.getPendingReReview(),
				row.getReReviewWithNewEvidence(), row.getInReview(), row.getCompleted(), row.getReferHc());
	}

	/** One page of case cards for all the caller's camps, or one of them. */
	public CaseListResponse list(Integer userID, CaseListRequest request, LocalDate today) {
		List<Integer> camps = doctorAccessService.allowedCampIDs(userID, request.getVanID());
		int page = request.getPage() == null ? 0 : request.getPage();
		int size = request.getSize() == null ? defaultSize : request.getSize();
		if (camps.isEmpty()) {
			return new CaseListResponse(List.of(), page, size, 0);
		}
		String search = blankToNull(request.getSearch());
		CaseSort sort = sortOrDefault(request);
		CaseListFilter filter = new CaseListFilter(camps, request.getTab(), request.getType(),
				request.getAiInvalidCxr(), search, sort, page, size);

		long total = caseListRepo.countPage(filter);
		if (total == 0 || (long) page * size >= total) {
			return new CaseListResponse(List.of(), page, size, total);
		}
		List<CaseCardRow> rows = caseListRepo.findPage(filter);
		Map<Long, List<RetestTestType>> openRetestsByCase = openRetests(rows);
		List<CaseCard> cards = new ArrayList<>();
		for (CaseCardRow row : rows) {
			List<RetestTestType> openRetests = openRetestsByCase.getOrDefault(row.getCaseID(), List.of());
			cards.add(toCard(row, openRetests, userID, today, lockTimeoutMinutes));
		}
		return new CaseListResponse(cards, page, size, total);
	}

	/** The sort asked for; otherwise oldest first for Pending and newest first for Completed and REFER_HC. */
	private static CaseSort sortOrDefault(CaseListRequest request) {
		if (request.getSort() != null) {
			return request.getSort();
		}
		if (request.getTab() == CaseTab.COMPLETED || request.getTab() == CaseTab.REFER_HC) {
			return CaseSort.DATE_LISTED_NEWEST;
		}
		return CaseSort.DATE_LISTED_OLDEST;
	}

	/** Open retest requests of the page's cases, one query. */
	private Map<Long, List<RetestTestType>> openRetests(List<CaseCardRow> rows) {
		List<Long> caseIDs = new ArrayList<>();
		for (CaseCardRow row : rows) {
			caseIDs.add(row.getCaseID());
		}

		// Each test type once per case, in a fixed order (XRAY, then NAAT).
		Map<Long, Set<RetestTestType>> testsByCase = new HashMap<>();
		for (RetestRequest request : retestRequestRepo.findByCaseIDInAndStatusInAndDeletedFalse(caseIDs, OPEN_RETEST)) {
			testsByCase.computeIfAbsent(request.getCaseID(), k -> EnumSet.noneOf(RetestTestType.class))
					.add(request.getTestType());
		}

		Map<Long, List<RetestTestType>> result = new HashMap<>();
		for (Map.Entry<Long, Set<RetestTestType>> entry : testsByCase.entrySet()) {
			result.put(entry.getKey(), new ArrayList<>(entry.getValue()));
		}
		return result;
	}

	/** Builds the card of one case; {@code lockTimeoutMinutes} gives the review's {@code lockedUntil}. */
	public static CaseCard toCard(CaseCardRow row, List<RetestTestType> openRetests, Integer userID, LocalDate today,
			int lockTimeoutMinutes) {
		boolean inReview = row.getStatus() == CaseStatus.IN_REVIEW;
		boolean inReviewFromReReview = inReview && row.getStatusBeforeReview() == CaseStatus.PENDING_RE_REVIEW;
		boolean reReview = row.getStatus() == CaseStatus.PENDING_RE_REVIEW || inReviewFromReReview;

		List<ListingReason> reasons = new ArrayList<>();
		if (row.isReasonAbnormalCxr()) {
			reasons.add(ListingReason.ABNORMAL_CXR);
		}
		if (row.isReasonNoCxrHighRisk()) {
			reasons.add(ListingReason.NO_CXR_HIGH_RISK);
		}
		if (row.isReasonChild()) {
			reasons.add(ListingReason.CHILD);
		}
		if (row.isReasonAiInvalidCxr()) {
			reasons.add(ListingReason.GOVT_TEST_AWAITING_RESULT);
		}

		Long daysWaiting = daysWaiting(row, reReview, today);
		InReviewInfo review = reviewInfo(row, inReview, userID, lockTimeoutMinutes);
		boolean newEvidence = reReview && row.getNewEvidenceAt() != null;
		Indicators indicators = new Indicators(symptomIndicator(row.getSymptomatic()), row.getXrayState(),
				row.getNaatState());

		NoXrayRetestReason noXrayRetest = AssessmentRules.noXrayRetestReason(row.isPregnant(), row.getDateOfBirth(),
				today);

		return new CaseCard(row.getCaseID(), row.getStatus(), row.getDateListed(), daysWaiting,
				new CampResponse(row.getVanID(), row.getVanName()), reasons, newEvidence, openRetests, review,
				beneficiary(row, today), indicators, row.isPregnant(), noXrayRetest == null, noXrayRetest);
	}

	/**
	 * Full days the case has waited: since it was listed, or since Re-review started for a Re-review case.
	 * Null for a completed case.
	 */
	private static Long daysWaiting(CaseCardRow row, boolean reReview, LocalDate today) {
		if (row.getStatus() == CaseStatus.COMPLETED) {
			return null;
		}
		LocalDateTime waitingSince = row.getDateListed();
		if (reReview && row.getReReviewSince() != null) {
			waitingSince = row.getReReviewSince();
		}
		if (waitingSince == null) {
			return null;
		}
		long days = ChronoUnit.DAYS.between(waitingSince.toLocalDate(), today);
		return Math.max(0, days);
	}

	/** Who reviews the case, whether it is the caller, and until when the review lasts without activity. */
	private static InReviewInfo reviewInfo(CaseCardRow row, boolean inReview, Integer userID, int lockTimeoutMinutes) {
		if (!inReview) {
			return new InReviewInfo(false, null, false, null);
		}
		boolean mine = userID != null && userID.equals(row.getLockedBy());
		LocalDateTime lockedUntil = null;
		if (row.getLockedAt() != null) {
			lockedUntil = row.getLockedAt().plusMinutes(lockTimeoutMinutes);
		}
		return new InReviewInfo(true, blankToNull(row.getLockedByName()), mine, lockedUntil);
	}

	/** SYMPTOMATIC / ASYMPTOMATIC; null when the person has no screening. */
	private static SymptomIndicator symptomIndicator(Boolean symptomatic) {
		if (symptomatic == null) {
			return null;
		}
		return symptomatic ? SymptomIndicator.SYMPTOMATIC : SymptomIndicator.ASYMPTOMATIC;
	}

	static BeneficiaryCard beneficiary(CaseCardRow row, LocalDate today) {
		String fullName = fullName(row.getFirstName(), row.getMiddleName(), row.getLastName());
		Integer age = ageInYears(row.getDateOfBirth(), today);

		// Relative: the father; if there is none, the spouse ("Husband" for a woman).
		String relativeName = blankToNull(row.getFatherName());
		String relation = null;
		if (relativeName != null) {
			relation = "Father";
		} else if (blankToNull(row.getSpouseName()) != null) {
			relativeName = blankToNull(row.getSpouseName());
			relation = "female".equalsIgnoreCase(trim(row.getGender())) ? "Husband" : "Spouse";
		}

		// Phone: the preferred number, else the first number; the 9999999999 placeholder is hidden.
		String phone = firstNonBlank(row.getPreferredPhone(), row.getPhone1());
		if (PHONE_PLACEHOLDER.equals(phone)) {
			phone = null;
		}

		// Village: the current village, else the permanent one.
		String village = firstNonBlank(row.getCurrentVillage(), row.getPermanentVillage());

		return new BeneficiaryCard(row.getBenRegID(), row.getBeneficiaryID(), blankToNull(row.getNikshayID()), fullName,
				age, blankToNull(row.getGender()), relativeName, relation, phone, village,
				blankToNull(row.getResidentialArea()));
	}

	/** First, middle and last name joined with spaces, skipping empty parts; null when all are empty. */
	static String fullName(String firstName, String middleName, String lastName) {
		List<String> parts = new ArrayList<>();
		for (String part : new String[] { firstName, middleName, lastName }) {
			if (blankToNull(part) != null) {
				parts.add(part.trim());
			}
		}
		return parts.isEmpty() ? null : String.join(" ", parts);
	}

	/** Full years from the date of birth to today; null when unknown or in the future. */
	static Integer ageInYears(LocalDate dateOfBirth, LocalDate today) {
		if (dateOfBirth == null || dateOfBirth.isAfter(today)) {
			return null;
		}
		return Period.between(dateOfBirth, today).getYears();
	}

	/** The first value that is not empty, trimmed; null when both are empty. */
	private static String firstNonBlank(String first, String second) {
		if (blankToNull(first) != null) {
			return first.trim();
		}
		return blankToNull(second);
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	private static String trim(String value) {
		return value == null ? "" : value.trim();
	}
}
