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

import com.iemr.tbmja.dto.clinicalassessment.XrayOrderRow;

/**
 * Writes the Clinical Specialist's X-ray reading into the Stop TB tables on submit: the X-ray order's result
 * (tb_diagnostic_result) and the person's TB suspected row (tb_suspected). Only the columns named here are
 * changed; created_date is kept, so the listing job does not see a new result.
 * <p>
 * Both tables are down-synced to the camp (MMU-API). Central picks a row the camp already has ('P') again only
 * when DownSynced is 'U' or last_mod_date is after DownSyncDate, and the camp applies it only when central's
 * last_mod_date is after its own. So each update here sets last_mod_date and moves a delivered row ('P') to 'U';
 * rows not yet sent ('N') or in conflict ('F') keep their state.
 */
@Repository
public class DiagnosticResultWriteRepo {

	private final NamedParameterJdbcTemplate jdbc;

	public DiagnosticResultWriteRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The order with this external order ID (not deleted) and its result row. A result is linked by the order's
	 * ID, or by the external order ID when the link is empty (older rows).
	 */
	public Optional<XrayOrderRow> findOrder(String externalOrderID) {
		List<XrayOrderRow> rows = jdbc.query("""
				SELECT o.id, o.beneficiary_id, o.order_type, o.visitCode,
				       (SELECT r.id
				          FROM tb_diagnostic_result r
				         WHERE (r.diagnostic_order_id = o.id
				                OR (r.diagnostic_order_id IS NULL AND r.external_order_id = o.external_order_id))
				           AND (r.deleted IS NULL OR r.deleted = 0)
				         ORDER BY r.id DESC
				         LIMIT 1) AS result_id
				  FROM tb_diagnostic_order o
				 WHERE o.external_order_id = :externalOrderID AND (o.deleted IS NULL OR o.deleted = 0)
				""", Map.of("externalOrderID", externalOrderID),
				(rs, i) -> new XrayOrderRow(rs.getLong("id"), rs.getObject("beneficiary_id", Long.class),
						rs.getString("order_type"), rs.getObject("visitCode", Long.class),
						rs.getObject("result_id", Long.class)));
		if (rows.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(rows.get(0));
	}

	/** Replaces the X-ray reading of a result row; the AI's confidence is cleared (raw_response_json is kept). */
	public int updateXrayResult(Long resultID, String resultSummary, boolean tbPresence, String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("resultID", resultID);
		params.put("summary", resultSummary);
		params.put("tbPresence", tbPresence);
		params.put("by", by);
		return jdbc.update("""
				UPDATE tb_diagnostic_result
				   SET result_summary = :summary, tb_presence = :tbPresence, tb_confidence = NULL, modified_by = :by,
				       last_mod_date = NOW(),
				       DownSynced = CASE WHEN DownSynced = 'P' THEN 'U' ELSE DownSynced END
				 WHERE id = :resultID
				""", params);
	}

	/**
	 * The person's latest TB suspected row (newest created_date, then highest id), the row FLW-API also writes X-ray
	 * results to; empty when there is none.
	 */
	public Optional<Long> findLatestTbSuspectedID(Long beneficiaryID) {
		List<Long> ids = jdbc.queryForList("""
				SELECT s.id
				  FROM tb_suspected s
				 WHERE s.ben_id = :beneficiaryID
				 ORDER BY s.created_date DESC, s.id DESC
				 LIMIT 1
				""", Map.of("beneficiaryID", beneficiaryID), Long.class);
		if (ids.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(ids.get(0));
	}

	/**
	 * Puts the doctor's X-ray reading on the TB suspected row; {@code tbConfirmed} also marks it TB confirmed.
	 * is_tb_confirmed is never set back to 0 (it may come from a positive NAAT); is_confirmed (ASHA incentive) and
	 * type_of_tb_case are not touched.
	 */
	public int updateTbSuspectedXray(Long tbSuspectedID, String chestXrayResult, boolean tbConfirmed, String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("id", tbSuspectedID);
		params.put("result", chestXrayResult);
		params.put("tbConfirmed", tbConfirmed);
		params.put("by", by);
		return jdbc.update("""
				UPDATE tb_suspected
				   SET is_chest_xray_done = 1, chest_xray_result = :result, modified_by = :by,
				       is_tb_confirmed = CASE WHEN :tbConfirmed THEN 1 ELSE is_tb_confirmed END,
				       last_mod_date = NOW(),
				       DownSynced = CASE WHEN DownSynced = 'P' THEN 'U' ELSE DownSynced END
				 WHERE id = :id
				""", params);
	}
}
