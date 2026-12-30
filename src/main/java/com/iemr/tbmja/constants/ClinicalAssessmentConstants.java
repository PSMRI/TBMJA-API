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
package com.iemr.tbmja.constants;

import java.util.Set;

import com.iemr.tbmja.data.enums.CaseStatus;

/** Fixed values of the clinical assessment module (listing rules, listing job, source data codes). */
public final class ClinicalAssessmentConstants {

	private ClinicalAssessmentConstants() {
	}

	// ---- Cases ----

	/** CreatedBy / ModifiedBy of rows the listing job writes. */
	public static final String JOB_USER = "tbmja-listing-job";

	/** Statuses of a case that is still open (on a doctor's list). */
	public static final Set<CaseStatus> OPEN_CASE_STATUSES = Set.of(CaseStatus.PENDING_INITIAL,
			CaseStatus.PENDING_RE_REVIEW, CaseStatus.IN_REVIEW);

	/** Life of a test document download link. */
	public static final int DOCUMENT_LINK_MINUTES = 5;

	// ---- Listing rules ----

	/** Reason C: aged 3 to 14 in full years. */
	public static final int CHILD_MIN_AGE = 3;
	public static final int CHILD_MAX_AGE = 14;

	// ---- No repeat X-ray (pregnant women and young children) ----

	/** A child aged 3 to 13 in full years gets no repeat chest X-ray. */
	public static final int NO_XRAY_RETEST_CHILD_MIN_AGE = 3;
	public static final int NO_XRAY_RETEST_CHILD_MAX_AGE = 13;

	// ---- Listing job ----

	/** MySQL named lock: one instance runs the job at a time. */
	public static final String LISTING_LOCK_NAME = "tbmja_case_listing";

	/** Rows of t_clinical_assessment_job_state. */
	public static final String LISTING_JOB_NAME = "CASE_LISTING";
	public static final String CHILD_CHECK_JOB_NAME = "CHILD_AGE_CHECK";

	/** t_sync_change_log keeps 30 days; an older watermark falls back to a full run. */
	public static final int CHANGE_LOG_DAYS = 29;

	/** Days the daily child check looks back when it has missed days. */
	public static final int CHILD_CHECK_MAX_DAYS = 7;

	/** Size of t_clinical_assessment_job_state.LastError. */
	public static final int MAX_ERROR_LENGTH = 2000;

	// ---- Source data codes (FLW-API / devices) ----

	/** tb_diagnostic_order.order_type of a chest X-ray. */
	public static final String XRAY_ORDER_TYPE = "XRAY_CHEST";

	/** tb_diagnostic_order.order_type values of a NAAT. */
	public static final Set<String> NAAT_ORDER_TYPES = Set.of("MTB", "MTB_PLUS");

	/** tb_diagnostic_order.status values that still wait for a result. */
	public static final Set<String> OPEN_ORDER_STATUSES = Set.of("PENDING", "IN_PROGRESS", "MANUAL_ENTRY");

	/** Provider of an order done on a government machine (FLW-API); older such orders have no provider. */
	public static final String GOVERNMENT_PROVIDER = "GOVERNMENT";

	/** Status of a government-machine order waiting for its result to be typed in. */
	public static final String MANUAL_ENTRY_STATUS = "MANUAL_ENTRY";

	/** Key-population answers that mean "no risk factor" (lower case, letters and digits only). */
	public static final Set<String> NO_KEY_POPULATION_ANSWERS = Set.of("", "none", "no", "na", "nil",
			"noneoftheabove", "notapplicable");

	/** HIV status answers that count as a risk factor (lower case, letters and digits only). */
	public static final Set<String> HIV_POSITIVE_ANSWERS = Set.of("positive", "reactive", "hivpositive", "hivreactive");
}
