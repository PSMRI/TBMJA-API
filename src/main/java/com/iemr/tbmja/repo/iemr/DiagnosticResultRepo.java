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
package com.iemr.tbmja.repo.iemr;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Saves the Clinical Specialist's outcome on the result of the chest X-ray the doctor read
 * (tb_diagnostic_result.clinical_assessment_result). The AI's own result (result_summary, tb_presence,
 * tb_confidence) and created_date are never changed.
 * <p>
 * The table is down-synced to the camp: central picks a delivered row ('P') again only when DownSynced is 'U' or
 * last_mod_date is after DownSyncDate. So the update sets last_mod_date and moves a delivered row ('P') to 'U'; rows
 * not yet sent ('N') or in conflict ('F') keep their state.
 */
@Repository
public class DiagnosticResultRepo {

	private final NamedParameterJdbcTemplate jdbc;

	public DiagnosticResultRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The latest result row of the chest X-ray order with this external order ID, only when the order belongs to
	 * this beneficiary (AMRIT ID). Empty when there is no such order or it has no result yet. A result is linked by
	 * the order's ID, or by the external order ID when that link is empty (older rows).
	 */
	public Optional<Long> findLatestXrayResultID(String externalOrderID, Long beneficiaryID) {
		Map<String, Object> params = new HashMap<>();
		params.put("externalOrderID", externalOrderID);
		params.put("beneficiaryID", beneficiaryID);
		List<Long> ids = jdbc.queryForList("""
				SELECT r.id
				  FROM tb_diagnostic_order o
				  JOIN tb_diagnostic_result r
				    ON (r.diagnostic_order_id = o.id
				        OR (r.diagnostic_order_id IS NULL AND r.external_order_id = o.external_order_id))
				   AND (r.deleted IS NULL OR r.deleted = 0)
				 WHERE o.external_order_id = :externalOrderID
				   AND o.beneficiary_id = :beneficiaryID
				   AND o.order_type = 'XRAY_CHEST'
				   AND (o.deleted IS NULL OR o.deleted = 0)
				 ORDER BY r.id DESC
				 LIMIT 1
				""", params, Long.class);
		if (ids.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(ids.get(0));
	}

	/** Puts the doctor's outcome (e.g. SUGGESTIVE_OF_TB) on the result row and marks it to be sent to the camp. */
	public int saveClinicalAssessmentResult(Long resultID, String outcome, String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("resultID", resultID);
		params.put("outcome", outcome);
		params.put("by", by);
		return jdbc.update("""
				UPDATE tb_diagnostic_result
				   SET clinical_assessment_result = :outcome, modified_by = :by, last_mod_date = NOW(),
				       DownSynced = CASE WHEN DownSynced = 'P' THEN 'U' ELSE DownSynced END
				 WHERE id = :resultID
				""", params);
	}
}
