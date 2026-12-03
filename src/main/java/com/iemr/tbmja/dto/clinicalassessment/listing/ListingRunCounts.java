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
package com.iemr.tbmja.dto.clinicalassessment.listing;

import org.springframework.core.NestedExceptionUtils;

import com.iemr.tbmja.data.enums.ListingChange;

/** Counts of one listing run, saved on the job state row. */
public class ListingRunCounts {

	private int listed;
	private int updated;
	private int withdrawn;
	private int failed;
	private String firstError;

	public void add(ListingChange change) {
		switch (change) {
		case LISTED -> listed++;
		case UPDATED -> updated++;
		case WITHDRAWN -> withdrawn++;
		case NONE -> {
		}
		}
	}

	public void failed(int beneficiaries, RuntimeException e) {
		failed += beneficiaries;
		if (firstError == null) {
			firstError = rootCause(e);
		}
	}

	/** The deepest cause, e.g. "SQLSyntaxErrorException: Unknown column ...", without the SQL text. */
	public static String rootCause(Throwable e) {
		Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
		return cause.getClass().getSimpleName() + ": " + cause.getMessage();
	}

	public int listed() {
		return listed;
	}

	public int updated() {
		return updated;
	}

	public int withdrawn() {
		return withdrawn;
	}

	public int failed() {
		return failed;
	}

	/** Null when nothing failed; else the count and the first error, for LastError. */
	public String errorSummary() {
		return failed == 0 ? null : failed + " beneficiaries failed; first error: " + firstError;
	}
}
