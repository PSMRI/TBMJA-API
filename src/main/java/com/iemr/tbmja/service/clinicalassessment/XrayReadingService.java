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

import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.XrayOrderRow;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DiagnosticResultWriteRepo;
import com.iemr.tbmja.service.clinicalassessment.assessment.AssessmentRules;

/**
 * The doctor's X-ray reading on submit, when the CXR quality is adequate:
 * <ol>
 * <li>{@link #checkOrder} - the order sent must be a chest X-ray of the case's beneficiary, of the visit assessed,
 * with a result;</li>
 * <li>{@link #record} - the order's result and the person's TB suspected row get the doctor's reading; "Suggestive
 * of TB" also marks the person TB confirmed.</li>
 * </ol>
 * Runs inside the submit's transaction: a failure saves nothing.
 */
@Service
public class XrayReadingService {

	private static final Logger logger = LoggerFactory.getLogger(XrayReadingService.class);

	static final String XRAY_ORDER_TYPE = "XRAY_CHEST";
	static final String NOT_AN_XRAY_OF_VISIT = "xrayExternalOrderID is not a chest X-ray order of this visit.";
	static final String NO_RESULT_YET = "This X-ray order has no result yet, so the reading cannot be recorded.";

	private final DiagnosticResultWriteRepo repo;

	public XrayReadingService(DiagnosticResultWriteRepo repo) {
		this.repo = repo;
	}

	/** 400 unless the order is a chest X-ray of the case's beneficiary on this visit and has a result. */
	public XrayOrderRow checkOrder(ClinicalAssessmentCase c, Long visitCode, String externalOrderID) {
		Optional<XrayOrderRow> found = repo.findOrder(externalOrderID.trim());
		if (found.isEmpty()) {
			throw new BadRequestException(NOT_AN_XRAY_OF_VISIT);
		}
		XrayOrderRow order = found.get();
		boolean xray = XRAY_ORDER_TYPE.equals(order.getOrderType());
		boolean sameBeneficiary = Objects.equals(order.getBeneficiaryID(), c.getBeneficiaryID());
		boolean sameVisit = Objects.equals(order.getVisitCode(), visitCode);
		if (!xray || !sameBeneficiary || !sameVisit) {
			throw new BadRequestException(NOT_AN_XRAY_OF_VISIT);
		}
		if (order.getResultID() == null) {
			throw new BadRequestException(NO_RESULT_YET);
		}
		return order;
	}

	/**
	 * Writes the outcome to the order's result and to the person's latest TB suspected row (skipped when there is
	 * none). INCONCLUSIVE leaves everything as it is. "Suggestive of TB" also marks the person TB confirmed.
	 */
	public void record(XrayOrderRow order, AssessmentOutcome outcome, Long caseID, String by) {
		// 1. The result value of the outcome; none for an inconclusive assessment.
		String result = AssessmentRules.xrayResultFor(outcome);
		if (result == null) {
			return;
		}

		// 2. The order's result becomes the doctor's reading.
		boolean suggestiveOfTb = outcome == AssessmentOutcome.SUGGESTIVE_OF_TB;
		repo.updateXrayResult(order.getResultID(), result, suggestiveOfTb, by);
		logger.info("X-ray reading recorded: caseID={}, orderID={}, result={}", caseID, order.getOrderID(), result);

		// 3. The same reading on the person's TB suspected record (TB confirmed for "Suggestive of TB").
		Optional<Long> tbSuspectedID = repo.findLatestTbSuspectedID(order.getBeneficiaryID());
		if (tbSuspectedID.isEmpty()) {
			logger.warn("No tb_suspected row for beneficiaryID={} (caseID={}): X-ray reading not recorded there",
					order.getBeneficiaryID(), caseID);
			return;
		}
		repo.updateTbSuspectedXray(tbSuspectedID.get(), result, suggestiveOfTb, by);
		logger.info("TB suspected updated: caseID={}, tbSuspectedID={}, result={}, tbConfirmed={}", caseID,
				tbSuspectedID.get(), result, suggestiveOfTb);
	}
}
