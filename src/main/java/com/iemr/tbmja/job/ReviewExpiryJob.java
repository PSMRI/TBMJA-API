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

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.JOB_USER;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;

/**
 * Ends reviews whose lock has timed out: no Review or draft save for {@code clinical-assessment.case.lock
 * .timeout-minutes}, or held by a doctor who is no longer an active Clinical Specialist. The case goes back to the
 * status it had before Review; the draft stays. There is no Cancel, so this (or a submit) is the only way a review
 * ends.
 * <p>
 * Runs on its own short schedule, independent of the listing job. One conditional UPDATE, safe to run on several
 * instances at once.
 */
@Component
public class ReviewExpiryJob {

	private static final Logger logger = LoggerFactory.getLogger(ReviewExpiryJob.class);

	private final ClinicalAssessmentCaseRepo caseRepo;
	private final int lockTimeoutMinutes;

	public ReviewExpiryJob(ClinicalAssessmentCaseRepo caseRepo,
			@Value("${clinical-assessment.case.lock.timeout-minutes:1440}") int lockTimeoutMinutes) {
		this.caseRepo = caseRepo;
		this.lockTimeoutMinutes = lockTimeoutMinutes;
	}

	@Scheduled(fixedDelayString = "${clinical-assessment.case.lock.expiry-interval-ms:60000}",
			initialDelayString = "${clinical-assessment.case.lock.expiry-interval-ms:60000}")
	@Transactional
	public void run() {
		int ended = caseRepo.expireReviews(lockTimeoutMinutes, JOB_USER);
		if (ended > 0) {
			logger.info("Review expiry: {} timed-out reviews ended", ended);
		}
	}
}
