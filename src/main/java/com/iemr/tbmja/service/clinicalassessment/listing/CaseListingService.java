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
package com.iemr.tbmja.service.clinicalassessment.listing;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.JOB_USER;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.OPEN_CASE_STATUSES;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.ListingChange;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NotListedReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.listing.AppTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.BeneficiaryEvidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.DeviceTestRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.Evidence;
import com.iemr.tbmja.dto.clinicalassessment.listing.IdentityRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingDecision;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingRunCounts;
import com.iemr.tbmja.dto.clinicalassessment.listing.ScreeningRecord;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestOrder;
import com.iemr.tbmja.dto.clinicalassessment.listing.TestResult;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;
import com.iemr.tbmja.service.clinicalassessment.listing.rules.EvidenceBuilder;
import com.iemr.tbmja.service.clinicalassessment.listing.rules.ListingRules;

/**
 * Brings the cases of a set of beneficiaries in line with their records.
 * Each beneficiary is handled in its own transaction, so one bad record does not stop the others.
 */
@Service
public class CaseListingService {

	private static final Logger logger = LoggerFactory.getLogger(CaseListingService.class);

	/** Retest requests not answered yet. */
	private static final Set<RetestStatus> OPEN_RETESTS = Set.of(RetestStatus.REQUESTED, RetestStatus.ORDERED);

	private final CaseEvidenceRepo evidenceRepo;
	private final ClinicalAssessmentCaseRepo caseRepo;
	private final TransactionTemplate transaction;
	private final RetestRequestRepo retestRequestRepo;

	public CaseListingService(CaseEvidenceRepo evidenceRepo, ClinicalAssessmentCaseRepo caseRepo,
			TransactionTemplate transaction, RetestRequestRepo retestRequestRepo) {
		this.evidenceRepo = evidenceRepo;
		this.caseRepo = caseRepo;
		this.transaction = transaction;
		this.retestRequestRepo = retestRequestRepo;
	}

	/** Evaluates one batch of beneficiaries and adds what happened to {@code counts}. */
	public void process(List<Long> benRegIDs, LocalDateTime now, ListingRunCounts counts) {
		Map<Long, BeneficiaryEvidence> evidence;
		try {
			evidence = loadEvidence(benRegIDs);
		} catch (RuntimeException e) {
			logger.error("Listing: could not read the records of a batch of {} beneficiaries", benRegIDs.size(), e);
			counts.failed(benRegIDs.size(), e);
			return;
		}
		for (Long benRegID : benRegIDs) {
			try {
				counts.add(transaction.execute(status -> apply(benRegID, evidence.get(benRegID), now)));
			} catch (RuntimeException e) {
				logger.error("Listing: benRegID={} failed", benRegID, e);
				counts.failed(1, e);
			}
		}
	}

	/** Reads the records of the batch with a fixed number of queries and builds each beneficiary's evidence. */
	Map<Long, BeneficiaryEvidence> loadEvidence(List<Long> benRegIDs) {
		// 1. Read the records of the whole batch, a few queries in total.
		List<ScreeningRecord> allScreenings = evidenceRepo.findScreenings(benRegIDs);
		List<AppTestRecord> allAppTests = evidenceRepo.findAppTests(benRegIDs);
		List<IdentityRecord> allIdentities = evidenceRepo.findIdentities(benRegIDs);

		// 2. Group them by beneficiary (the queries return each beneficiary's rows latest first).
		Map<Long, List<ScreeningRecord>> screeningsByBen = new HashMap<>();
		for (ScreeningRecord screening : allScreenings) {
			screeningsByBen.computeIfAbsent(screening.getBenRegID(), k -> new ArrayList<>()).add(screening);
		}
		Map<Long, List<AppTestRecord>> appTestsByBen = new HashMap<>();
		for (AppTestRecord appTest : allAppTests) {
			appTestsByBen.computeIfAbsent(appTest.getBenRegID(), k -> new ArrayList<>()).add(appTest);
		}
		Map<Long, IdentityRecord> identityByBen = new HashMap<>();
		for (IdentityRecord identity : allIdentities) {
			identityByBen.putIfAbsent(identity.getBenRegID(), identity); // the first row is the newest mapping
		}

		// 3. Device orders are stored by AMRIT ID, not by registration ID.
		Set<Long> amritIDs = new HashSet<>();
		for (IdentityRecord identity : identityByBen.values()) {
			if (identity.getBeneficiaryID() != null) {
				amritIDs.add(identity.getBeneficiaryID());
			}
		}
		Map<Long, List<DeviceTestRecord>> deviceTestsByAmritID = new HashMap<>();
		if (!amritIDs.isEmpty()) {
			for (DeviceTestRecord deviceTest : evidenceRepo.findDeviceTests(new ArrayList<>(amritIDs))) {
				Long amritID = deviceTest.getBeneficiaryID();
				deviceTestsByAmritID.computeIfAbsent(amritID, k -> new ArrayList<>()).add(deviceTest);
			}
		}

		// 4. Build each beneficiary's evidence.
		Map<Long, BeneficiaryEvidence> evidenceByBen = new LinkedHashMap<>();
		for (Long benRegID : benRegIDs) {
			IdentityRecord identity = identityByBen.get(benRegID);
			Long amritID = identity == null ? null : identity.getBeneficiaryID();
			LocalDate dateOfBirth = identity == null ? null : identity.getDateOfBirth();

			List<ScreeningRecord> screenings = screeningsByBen.getOrDefault(benRegID, List.of());
			List<AppTestRecord> appTests = appTestsByBen.getOrDefault(benRegID, List.of());
			List<DeviceTestRecord> deviceTests = amritID == null ? List.of()
					: deviceTestsByAmritID.getOrDefault(amritID, List.of());

			BeneficiaryEvidence evidence = EvidenceBuilder.build(screenings, appTests, deviceTests, dateOfBirth);
			evidenceByBen.put(benRegID, evidence.withBeneficiaryID(amritID));
		}
		return evidenceByBen;
	}

	/**
	 * <ul>
	 * <li>Listed, no open case: a new Pending Initial case, unless the evidence is the same the last closed
	 * case already had (one case per episode).</li>
	 * <li>Open case: evidence refreshed; reasons refreshed only while still listed.</li>
	 * <li>Not listed and the open case is untouched Pending Initial: withdrawn, except while a result is
	 * awaited (the case waits for it). A case with a draft or a submitted review, Re-review or In review
	 * stays; the doctor decides.</li>
	 * </ul>
	 */
	ListingChange apply(Long benRegID, BeneficiaryEvidence evidence, LocalDateTime now) {
		ListingDecision decision = ListingRules.decide(evidence.getEvidence(), now.toLocalDate());
		Optional<ClinicalAssessmentCase> open = caseRepo
				.findFirstByBenRegIDAndStatusInAndDeletedFalseOrderByCaseIDDesc(benRegID, OPEN_CASE_STATUSES);

		if (open.isEmpty()) {
			if (!decision.listed() || !newEpisode(benRegID, evidence)) {
				return ListingChange.NONE;
			}
			ClinicalAssessmentCase created = caseRepo.save(newCase(benRegID, evidence, decision, now));
			logger.info("Listing: case {} created for benRegID={} on van {}, reasons {}", created.getCaseID(),
					benRegID, created.getVanID(), decision.getReasons());
			return ListingChange.LISTED;
		}

		ClinicalAssessmentCase current = open.get();
		boolean updated = updateEvidence(current, evidence, decision);
		updated |= flagNewEvidence(current, evidence);
		updated |= updateRetests(current, evidence) > 0;
		if (!decision.listed() && current.getStatus() == CaseStatus.PENDING_INITIAL
				&& decision.getNotListedReason() != NotListedReason.RESULT_PENDING
				&& caseRepo.withdrawUntouched(current.getCaseID(), decision.getNotListedReason().name(),
						JOB_USER) == 1) {
			logger.info("Listing: case {} withdrawn ({})", current.getCaseID(), decision.getNotListedReason());
			return ListingChange.WITHDRAWN;
		}
		return updated ? ListingChange.UPDATED : ListingChange.NONE;
	}

	/** Flags "New evidence" when the newest real result came after the case's last submit. */
	private boolean flagNewEvidence(ClinicalAssessmentCase c, BeneficiaryEvidence evidence) {
		if (evidence.getResults().isEmpty()) {
			return false;
		}
		LocalDateTime newest = evidence.getResults().get(evidence.getResults().size() - 1).getAt();
		if (newest != null && caseRepo.markNewEvidence(c.getCaseID(), newest, JOB_USER) == 1) {
			logger.info("Listing: case {} has new evidence", c.getCaseID());
			return true;
		}
		return false;
	}

	/**
	 * Moves the case's open retest requests forward from the camp's data (the camp only reads these rows):
	 * <ol>
	 * <li>REQUESTED with no OrderID, and the camp has placed a device order of that test after the request:
	 * the first such order becomes the request's order (OrderID, OrderedAt) and the request is ORDERED.</li>
	 * <li>The test has a result: the result of the request's own order, else the first result of that test
	 * recorded after the request (an app result has no order). The request is DONE.</li>
	 * </ol>
	 * Returns how many requests changed.
	 */
	private int updateRetests(ClinicalAssessmentCase c, BeneficiaryEvidence evidence) {
		if (evidence.getResults().isEmpty() && evidence.getOrders().isEmpty()) {
			return 0;
		}
		List<RetestRequest> open = retestRequestRepo.findByCaseIDInAndStatusInAndDeletedFalse(List.of(c.getCaseID()),
				OPEN_RETESTS);
		int changed = 0;
		for (RetestRequest request : open) {
			boolean ordered = linkOrder(request, evidence.getOrders());
			boolean done = closeWithResult(request, evidence.getResults());
			if (ordered || done) {
				request.setModifiedBy(JOB_USER);
				if ("P".equals(request.getDownSynced())) {
					request.setDownSynced("U");
				}
				retestRequestRepo.save(request);
				logger.info("Listing: retest request {} ({}) of case {} is now {}", request.getRetestRequestID(),
						request.getTestType(), c.getCaseID(), request.getStatus());
				changed++;
			}
		}
		return changed;
	}

	/** Step 1 of {@link #updateRetests}: fills OrderID / OrderedAt and sets ORDERED. True when it did. */
	private static boolean linkOrder(RetestRequest request, List<TestOrder> orders) {
		if (request.getStatus() != RetestStatus.REQUESTED || request.getOrderID() != null) {
			return false;
		}
		Optional<TestOrder> order = matchingOrder(request, orders);
		if (order.isEmpty()) {
			return false;
		}
		request.setOrderID(order.get().getOrderID());
		request.setOrderedAt(order.get().getOrderedAt());
		request.setStatus(RetestStatus.ORDERED);
		return true;
	}

	/** Step 2 of {@link #updateRetests}: sets DONE when the test has a result. True when it did. */
	private static boolean closeWithResult(RetestRequest request, List<TestResult> results) {
		Optional<TestResult> result = matchingResult(request, results);
		if (result.isEmpty()) {
			return false;
		}
		request.setStatus(RetestStatus.DONE);
		request.setDoneAt(result.get().getAt());
		return true;
	}

	/** The camp's order for a retest request: the first device order of the same test placed after the request. */
	static Optional<TestOrder> matchingOrder(RetestRequest request, List<TestOrder> orders) {
		if (request.getRequestedAt() == null) {
			return Optional.empty();
		}
		// Orders are oldest first, so the first match is the earliest order after the request.
		for (TestOrder order : orders) {
			boolean sameTest = order.getTest() == request.getTestType();
			boolean afterRequest = order.getOrderedAt() != null
					&& !order.getOrderedAt().isBefore(request.getRequestedAt());
			boolean hasID = order.getOrderID() != null;
			if (sameTest && afterRequest && hasID) {
				return Optional.of(order);
			}
		}
		return Optional.empty();
	}

	/** The result that answers a retest request: by its OrderID first, else the first newer result of the test. */
	static Optional<TestResult> matchingResult(RetestRequest request, List<TestResult> results) {
		// 1. The result of the request's own device order, once the job has linked it (OrderID).
		if (request.getOrderID() != null) {
			for (TestResult result : results) {
				boolean sameTest = result.getTest() == request.getTestType();
				if (sameTest && request.getOrderID().equals(result.getOrderID())) {
					return Optional.of(result);
				}
			}
		}

		// 2. Otherwise the first result of the same test recorded after the request (results are oldest first).
		if (request.getRequestedAt() == null) {
			return Optional.empty();
		}
		for (TestResult result : results) {
			boolean sameTest = result.getTest() == request.getTestType();
			boolean afterRequest = result.getAt() != null && result.getAt().isAfter(request.getRequestedAt());
			if (sameTest && afterRequest) {
				return Optional.of(result);
			}
		}
		return Optional.empty();
	}

	/** True when there is no earlier case, or the records are newer than the end of the last one. */
	private boolean newEpisode(Long benRegID, BeneficiaryEvidence evidence) {
		Optional<ClinicalAssessmentCase> last = caseRepo.findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(benRegID);
		if (last.isEmpty()) {
			return true;
		}
		// When did the last case end? A completed or referred (REFER_HC) case: when the doctor closed it. A withdrawn
		// case: the time of the evidence it was withdrawn on.
		ClinicalAssessmentCase lastCase = last.get();
		LocalDateTime closedAt;
		boolean closedByDoctor = lastCase.getStatus() == CaseStatus.COMPLETED
				|| lastCase.getStatus() == CaseStatus.REFER_HC;
		if (closedByDoctor) {
			closedAt = lastCase.getCompletedDate();
		} else {
			closedAt = lastCase.getEvidenceUpdatedAt();
		}
		if (closedAt == null) {
			return true;
		}
		return evidence.getUpdatedAt() != null && evidence.getUpdatedAt().isAfter(closedAt);
	}

	private static ClinicalAssessmentCase newCase(Long benRegID, BeneficiaryEvidence evidence,
			ListingDecision decision, LocalDateTime now) {
		ClinicalAssessmentCase c = new ClinicalAssessmentCase();
		c.setBenRegID(benRegID);
		c.setBeneficiaryID(evidence.getBeneficiaryID());
		c.setVanID(evidence.getEvidence().getVanID());
		c.setProviderServiceMapID(evidence.getProviderServiceMapID());
		setReasons(c, decision.getReasons());
		c.setXrayState(evidence.getEvidence().getXray());
		c.setNaatState(evidence.getEvidence().getNaat());
		c.setSymptomatic(evidence.getEvidence().isSymptomatic());
		c.setIsPregnant(evidence.getEvidence().isPregnant());
		c.setLatestScreeningID(evidence.getLatestScreeningID());
		c.setLatestDiagnosticsID(evidence.getLatestDiagnosticsID());
		c.setEvidenceUpdatedAt(evidence.getUpdatedAt());
		c.setStatus(CaseStatus.PENDING_INITIAL);
		c.setDateListed(now);
		c.setCreatedBy(JOB_USER);
		return c;
	}

	/** Writes the new evidence when it differs from what the case has. Returns true when it wrote. */
	private boolean updateEvidence(ClinicalAssessmentCase current, BeneficiaryEvidence evidence,
			ListingDecision decision) {
		// Reasons: refreshed while the person is still listed; kept as they were otherwise.
		boolean reasonA = current.getReasonAbnormalCxr();
		boolean reasonB = current.getReasonNoCxrHighRisk();
		boolean reasonC = current.getReasonChild();
		boolean reasonD = current.getReasonAiInvalidCxr();
		if (decision.listed()) {
			reasonA = decision.getReasons().contains(ListingReason.ABNORMAL_CXR);
			reasonB = decision.getReasons().contains(ListingReason.NO_CXR_HIGH_RISK);
			reasonC = decision.getReasons().contains(ListingReason.CHILD);
			reasonD = decision.getReasons().contains(ListingReason.GOVT_TEST_AWAITING_RESULT);
		}
		Evidence e = evidence.getEvidence();

		boolean nothingChanged = Objects.equals(current.getReasonAbnormalCxr(), reasonA)
				&& Objects.equals(current.getReasonNoCxrHighRisk(), reasonB)
				&& Objects.equals(current.getReasonChild(), reasonC)
				&& Objects.equals(current.getReasonAiInvalidCxr(), reasonD)
				&& current.getXrayState() == e.getXray()
				&& current.getNaatState() == e.getNaat()
				&& Objects.equals(current.getSymptomatic(), e.isSymptomatic())
				&& Objects.equals(current.getIsPregnant(), e.isPregnant())
				&& Objects.equals(current.getLatestScreeningID(), evidence.getLatestScreeningID())
				&& Objects.equals(current.getLatestDiagnosticsID(), evidence.getLatestDiagnosticsID())
				&& Objects.equals(current.getEvidenceUpdatedAt(), evidence.getUpdatedAt());
		if (nothingChanged) {
			return false;
		}

		caseRepo.updateEvidence(current.getCaseID(), reasonA, reasonB, reasonC, reasonD, e.getXray(), e.getNaat(),
				e.isSymptomatic(), e.isPregnant(),
				evidence.getLatestScreeningID(), evidence.getLatestDiagnosticsID(), evidence.getUpdatedAt(), JOB_USER);
		return true;
	}

	private static void setReasons(ClinicalAssessmentCase c, Set<ListingReason> reasons) {
		c.setReasonAbnormalCxr(reasons.contains(ListingReason.ABNORMAL_CXR));
		c.setReasonNoCxrHighRisk(reasons.contains(ListingReason.NO_CXR_HIGH_RISK));
		c.setReasonChild(reasons.contains(ListingReason.CHILD));
		c.setReasonAiInvalidCxr(reasons.contains(ListingReason.GOVT_TEST_AWAITING_RESULT));
	}
}
