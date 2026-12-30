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

import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.iemr.tbmja.data.enums.AssessmentOutcome;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.AssessmentRequest;
import com.iemr.tbmja.dto.clinicalassessment.LatestXrayOrder;
import com.iemr.tbmja.exception.BadRequestException;
import com.iemr.tbmja.repo.iemr.DiagnosticResultRepo;

/**
 * The X-ray result of a CXR Assessment submit (fromCXRAssessment=true). The CXR Assessment tab uses the old form, and
 * the doctor's reading becomes the result of the beneficiary's latest chest X-ray:
 * <ol>
 * <li>{@link #checkOrder} - before anything is saved: the X-ray order is sent, the outcome is one of the old form's,
 * and the order is the beneficiary's latest chest X-ray, not closed, with a camp to send the result to.</li>
 * <li>{@link #writeResult} - the result row is overwritten, or created when the order has none yet, and the order
 * is completed. Inconclusive leaves the result as it is.</li>
 * </ol>
 * Only the result row and the order change: tb_suspected, MTB follow-up orders and retests are left alone.
 */
@Service
public class CxrResultService {

	private static final Logger logger = LoggerFactory.getLogger(CxrResultService.class);

	public static final String XRAY_ORDER_REQUIRED = "xrayExternalOrderID is required for a CXR assessment.";
	public static final String OUTCOME_NOT_ALLOWED = "A CXR assessment outcome must be NORMAL, SUGGESTIVE_OF_TB, "
			+ "NOT_SUGGESTIVE_OF_TB or INCONCLUSIVE.";
	public static final String NOT_THE_LATEST_XRAY = "xrayExternalOrderID must be the beneficiary's latest chest "
			+ "X-ray order.";
	public static final String ORDER_CLOSED = "This X-ray order is closed, so its result cannot be changed.";
	public static final String ORDER_HAS_NO_CAMP = "This X-ray order has no camp, so its result cannot be sent.";

	/** the X-ray results written for the old form's outcomes, as FLW-API writes them */
	static final String RESULT_NORMAL = "Normal";
	static final String RESULT_TB_PRESUMPTIVE = "TB Presumptive";
	static final String RESULT_ABNORMAL_NOT_TB = "Abnormal but not TB Presumptive";

	private static final String COMPLETED = "COMPLETED";
	private static final String CLOSED = "CLOSED";

	private static final Set<AssessmentOutcome> CXR_OUTCOMES = Set.of(AssessmentOutcome.NORMAL,
			AssessmentOutcome.SUGGESTIVE_OF_TB, AssessmentOutcome.NOT_SUGGESTIVE_OF_TB, AssessmentOutcome.INCONCLUSIVE);

	private final DiagnosticResultRepo diagnosticResultRepo;

	public CxrResultService(DiagnosticResultRepo diagnosticResultRepo) {
		this.diagnosticResultRepo = diagnosticResultRepo;
	}

	/** 400 unless the form can be written to the beneficiary's latest chest X-ray; returns that order. */
	public LatestXrayOrder checkOrder(ClinicalAssessmentCase c, AssessmentRequest request) {
		String externalOrderID = request.getXrayExternalOrderID();
		if (externalOrderID == null || externalOrderID.isBlank()) {
			throw new BadRequestException(XRAY_ORDER_REQUIRED);
		}
		if (request.getOutcome() == null || !CXR_OUTCOMES.contains(request.getOutcome())) {
			throw new BadRequestException(OUTCOME_NOT_ALLOWED);
		}
		Optional<LatestXrayOrder> found = diagnosticResultRepo.findLatestXrayOrder(c.getBeneficiaryID());
		if (found.isEmpty() || !externalOrderID.trim().equals(found.get().getExternalOrderID())) {
			throw new BadRequestException(NOT_THE_LATEST_XRAY);
		}
		LatestXrayOrder order = found.get();
		if (CLOSED.equals(order.getStatus())) {
			throw new BadRequestException(ORDER_CLOSED);
		}
		// Inconclusive writes no result, so only the others need a camp to send it to.
		boolean writesResult = request.getOutcome() != AssessmentOutcome.INCONCLUSIVE;
		if (writesResult && order.getVanID() == null) {
			throw new BadRequestException(ORDER_HAS_NO_CAMP);
		}
		return order;
	}

	/**
	 * Writes the doctor's reading as the X-ray's result and completes the order. Inconclusive keeps the result: only
	 * the outcome is noted on an existing result row.
	 */
	public void writeResult(ClinicalAssessmentCase c, LatestXrayOrder order, AssessmentOutcome outcome, String by) {
		String resultSummary = resultSummaryFor(outcome);
		if (resultSummary == null) {
			if (order.getResultID() != null) {
				diagnosticResultRepo.saveClinicalAssessmentResult(order.getResultID(), outcome.name(), by);
			}
			logger.info("CXR assessment inconclusive, X-ray result kept: caseID={}, orderID={}", c.getCaseID(),
					order.getOrderID());
			return;
		}

		boolean tbPresence = outcome == AssessmentOutcome.SUGGESTIVE_OF_TB;
		if (order.getResultID() != null) {
			diagnosticResultRepo.overwriteXrayResult(order.getResultID(), resultSummary, tbPresence, outcome.name(),
					by);
			logger.info("CXR assessment overwrote X-ray result: caseID={}, resultID={}, result={}", c.getCaseID(),
					order.getResultID(), resultSummary);
		} else {
			diagnosticResultRepo.insertXrayResult(order, c.getBeneficiaryID(), resultSummary, tbPresence,
					outcome.name(), by);
			logger.info("CXR assessment created X-ray result: caseID={}, orderID={}, result={}", c.getCaseID(),
					order.getOrderID(), resultSummary);
		}

		if (!COMPLETED.equals(order.getStatus())) {
			diagnosticResultRepo.completeXrayOrder(order.getOrderID(), by);
			logger.info("CXR assessment completed X-ray order: caseID={}, orderID={}, was {}", c.getCaseID(),
					order.getOrderID(), order.getStatus());
		}
	}

	/** The X-ray result of an old-form outcome; null for Inconclusive (the result is kept). */
	static String resultSummaryFor(AssessmentOutcome outcome) {
		if (outcome == AssessmentOutcome.NORMAL) {
			return RESULT_NORMAL;
		}
		if (outcome == AssessmentOutcome.SUGGESTIVE_OF_TB) {
			return RESULT_TB_PRESUMPTIVE;
		}
		if (outcome == AssessmentOutcome.NOT_SUGGESTIVE_OF_TB) {
			return RESULT_ABNORMAL_NOT_TB;
		}
		return null;
	}
}
