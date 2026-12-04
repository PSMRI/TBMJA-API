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

import java.time.LocalDateTime;
import java.util.List;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The evidence of one beneficiary plus what the case row keeps about where it came from.
 */
@Data
@NoArgsConstructor
public class BeneficiaryEvidence {

	/** input of {@link ListingRules} */
	private Evidence evidence;

	/** tb_screening.id of the latest screening; null when none */
	private Long latestScreeningID;

	/** tb_stoptb_diagnostics.id of the latest app test row; null when none */
	private Long latestDiagnosticsID;

	/** service line of the latest screening (else app test row); null when unknown */
	private Integer providerServiceMapID;

	/** time of the newest record used; null when there is no record at all */
	private LocalDateTime updatedAt;

	/** AMRIT ID (db_identity); null when unknown */
	private Long beneficiaryID;

	/** every real X-ray and NAAT result (app and device), oldest first */
	private List<TestResult> results;

	private List<TestOrder> orders;

	public BeneficiaryEvidence(Evidence evidence, Long latestScreeningID, Long latestDiagnosticsID,
			Integer providerServiceMapID, LocalDateTime updatedAt, Long beneficiaryID, List<TestResult> results,
			List<TestOrder> orders) {
		results = results == null ? List.of() : List.copyOf(results);
		orders = orders == null ? List.of() : List.copyOf(orders);
		this.evidence = evidence;
		this.latestScreeningID = latestScreeningID;
		this.latestDiagnosticsID = latestDiagnosticsID;
		this.providerServiceMapID = providerServiceMapID;
		this.updatedAt = updatedAt;
		this.beneficiaryID = beneficiaryID;
		this.results = results;
		this.orders = orders;
	}

	public BeneficiaryEvidence withBeneficiaryID(Long id) {
		return new BeneficiaryEvidence(evidence, latestScreeningID, latestDiagnosticsID, providerServiceMapID,
				updatedAt, id, results, orders);
	}
}
