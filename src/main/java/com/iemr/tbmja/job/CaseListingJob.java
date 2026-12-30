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
package com.iemr.tbmja.job;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHANGE_LOG_DAYS;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_CHECK_JOB_NAME;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_CHECK_MAX_DAYS;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_MIN_AGE;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.LISTING_JOB_NAME;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.LISTING_LOCK_NAME;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.MAX_ERROR_LENGTH;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.iemr.tbmja.data.iemr.CaseListingJobState;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingRunCounts;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.CaseListingJobStateRepo;

import com.iemr.tbmja.service.clinicalassessment.listing.CaseListingService;

/**
 * The listing job. Runs on a cron (once a day at 2 AM by default), on one instance at a time:
 * <ol>
 * 
 * <li>re-evaluates every beneficiary whose Stop TB records reached this server since the watermark (minus an
 * overlap), or everyone on the first run or after a gap longer than the change log keeps;</li>
 * <li>once a day, re-evaluates beneficiaries with Stop TB records who turned 3 since the last check;</li>
 * <li>saves the watermark and the counts. The watermark only moves when nothing failed, so a failed
 * beneficiary is tried again on the next run.</li>
 * </ol>
 */
@Component
@ConditionalOnProperty(name = "clinical-assessment.listing.job.enabled", havingValue = "true", matchIfMissing = true)
public class CaseListingJob {

	private static final Logger logger = LoggerFactory.getLogger(CaseListingJob.class);

	private final JobLock jobLock;
	private final CaseEvidenceRepo evidenceRepo;
	private final CaseListingJobStateRepo stateRepo;
	private final CaseListingService listingService;
	private final int overlapMinutes;
	private final int batchSize;

	public CaseListingJob(JobLock jobLock, CaseEvidenceRepo evidenceRepo, CaseListingJobStateRepo stateRepo,
			CaseListingService listingService,
			@Value("${clinical-assessment.listing.job.overlap-minutes:10}") int overlapMinutes,
			@Value("${clinical-assessment.listing.job.batch-size:500}") int batchSize) {
		this.jobLock = jobLock;
		this.evidenceRepo = evidenceRepo;
		this.stateRepo = stateRepo;
		this.listingService = listingService;
		this.overlapMinutes = overlapMinutes;
		this.batchSize = batchSize;
		
	}

	/** Runs on the cron (default 2 AM every day) in the given time zone (default India time). */
	@Scheduled(cron = "${clinical-assessment.listing.job.cron:0 0 2 * * *}",
			zone = "${clinical-assessment.listing.job.zone:Asia/Kolkata}")
	public void run() {
		if (!jobLock.runExclusively(LISTING_LOCK_NAME, this::runLocked)) {
			logger.debug("Listing job skipped: running on another instance");
		}
	}

	void runLocked() {
		LocalDateTime now = evidenceRepo.databaseNow();
		CaseListingJobState state = stateRepo.findById(LISTING_JOB_NAME).orElseGet(() -> newState(LISTING_JOB_NAME));
		state.setLastRunStartedAt(now);
		ListingRunCounts counts = new ListingRunCounts();
		String error = null;
		try {
			LocalDateTime watermark = state.getWatermark();
			boolean fullRun = watermark == null || watermark.isBefore(now.minusDays(CHANGE_LOG_DAYS));
			List<Long> changed = fullRun ? evidenceRepo.findAllBeneficiaries()
					: changedOrAwaitingResult(watermark.minusMinutes(overlapMinutes), now);
			logger.info("Listing job: {} beneficiaries to check ({})", changed.size(),
					fullRun ? "full run" : "changed since " + watermark);
			processInBatches(changed, now, counts);

			checkChildrenTurningThree(now, counts);
			error = counts.errorSummary();
			if (error == null) {
				state.setWatermark(now);
			}
		} catch (RuntimeException e) {
			logger.error("Listing job failed", e);
			error = ListingRunCounts.rootCause(e);
		}
		state.setLastRunFinishedAt(evidenceRepo.databaseNow());
		state.setLastRunListed(counts.listed());
		state.setLastRunUpdated(counts.updated());
		state.setLastRunWithdrawn(counts.withdrawn());
		state.setLastError(error == null || error.length() <= MAX_ERROR_LENGTH ? error
				: error.substring(0, MAX_ERROR_LENGTH));
		stateRepo.save(state);
		logger.info("Listing job done: {} listed, {} updated, {} withdrawn, {} failed", counts.listed(),
				counts.updated(), counts.withdrawn(), counts.failed());
	}

	/**
	 * The nightly run's beneficiaries: those changed since {@code since}, plus those with a government-machine test
	 * waiting for its result whose documents came later than the order (a document does not reach the change log).
	 * Each beneficiary once.
	 */
	private List<Long> changedOrAwaitingResult(LocalDateTime since, LocalDateTime now) {
		Set<Long> beneficiaries = new LinkedHashSet<>(evidenceRepo.findChangedBeneficiaries(since, now));
		List<Long> awaitingResult = evidenceRepo.findGovtTestsAwaitingResult();
		int before = beneficiaries.size();
		beneficiaries.addAll(awaitingResult);
		logger.info("Listing job: {} government test(s) awaiting result found, {} not already in the changed list",
				awaitingResult.size(), beneficiaries.size() - before);
		return new ArrayList<>(beneficiaries);
	}

	/**
	 * Children who turned 3 have no new record, so the change log does not bring them. Runs once a day,
	 * covering the days since the last check (at most CHILD_CHECK_MAX_DAYS). Births on the day before
	 * are included too, so a 29 February birthday is caught on 1 March; re-checking is harmless.
	 */
	void checkChildrenTurningThree(LocalDateTime now, ListingRunCounts counts) {
		LocalDate today = now.toLocalDate();
		CaseListingJobState state = stateRepo.findById(CHILD_CHECK_JOB_NAME).orElseGet(() -> newState(CHILD_CHECK_JOB_NAME));
		LocalDate lastChecked = state.getWatermark() == null ? null : state.getWatermark().toLocalDate();
		if (lastChecked != null && !lastChecked.isBefore(today)) {
			return;
		}
		// Check from the day after the last check. First run, or a gap longer than CHILD_CHECK_MAX_DAYS: today only.
		LocalDate firstDay = today;
		boolean recentlyChecked = lastChecked != null && !lastChecked.isBefore(today.minusDays(CHILD_CHECK_MAX_DAYS));
		if (recentlyChecked) {
			firstDay = lastChecked.plusDays(1);
		}
		LocalDate bornFrom = firstDay.minusYears(CHILD_MIN_AGE).minusDays(1);
		LocalDate bornBefore = today.minusYears(CHILD_MIN_AGE).plusDays(1);

		state.setLastRunStartedAt(now);
		int failedBefore = counts.failed();
		List<Long> children = evidenceRepo.findBornBetween(bornFrom, bornBefore);
		logger.info("Listing job: {} children born {} to {} to check", children.size(), bornFrom,
				bornBefore.minusDays(1));
		processInBatches(children, now, counts);
		if (counts.failed() == failedBefore) {
			state.setWatermark(today.atStartOfDay());
		}
		state.setLastRunFinishedAt(evidenceRepo.databaseNow());
		stateRepo.save(state);
	}

	private void processInBatches(List<Long> benRegIDs, LocalDateTime now, ListingRunCounts counts) {
		for (int from = 0; from < benRegIDs.size(); from += batchSize) {
			listingService.process(benRegIDs.subList(from, Math.min(from + batchSize, benRegIDs.size())), now, counts);
		}
	}

	private static CaseListingJobState newState(String jobName) {
		CaseListingJobState state = new CaseListingJobState();
		state.setJobName(jobName);
		return state;
	}
}
