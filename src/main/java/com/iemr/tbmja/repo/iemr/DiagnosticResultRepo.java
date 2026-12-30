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

import com.iemr.tbmja.dto.clinicalassessment.LatestXrayOrder;

/**
 * Saves the Clinical Specialist's outcome on the result of the chest X-ray the doctor read
 * (tb_diagnostic_result.clinical_assessment_result). On a Clinical Assessment submit the AI's own result
 * (result_summary, tb_presence, tb_confidence) and created_date are never changed.
 * <p>
 * The exception is a CXR Assessment submit (fromCXRAssessment=true): the doctor's reading then becomes the X-ray's
 * result. The result row is overwritten, or created when the order has none yet, and the order is completed.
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

	/**
	 * The beneficiary's latest chest X-ray order (newest created_date, then highest id; deleted orders skipped), with
	 * the id of its latest result row (null when it has none). Empty when the beneficiary has no X-ray order.
	 */
	public Optional<LatestXrayOrder> findLatestXrayOrder(Long beneficiaryID) {
		List<LatestXrayOrder> rows = jdbc.query("""
				SELECT o.id, o.external_order_id, o.status, o.vanID, o.parkingPlaceID,
				       (SELECT r.id
				          FROM tb_diagnostic_result r
				         WHERE (r.diagnostic_order_id = o.id
				                OR (r.diagnostic_order_id IS NULL AND r.external_order_id = o.external_order_id))
				           AND (r.deleted IS NULL OR r.deleted = 0)
				         ORDER BY r.id DESC
				         LIMIT 1) AS result_id
				  FROM tb_diagnostic_order o
				 WHERE o.beneficiary_id = :beneficiaryID
				   AND o.order_type = 'XRAY_CHEST'
				   AND (o.deleted IS NULL OR o.deleted = 0)
				 ORDER BY o.created_date DESC, o.id DESC
				 LIMIT 1
				""", Map.of("beneficiaryID", beneficiaryID),
				(rs, i) -> new LatestXrayOrder(rs.getLong("id"), rs.getString("external_order_id"),
						rs.getString("status"), rs.getObject("vanID", Integer.class),
						rs.getObject("parkingPlaceID", Integer.class), rs.getObject("result_id", Long.class)));
		if (rows.isEmpty()) {
			return Optional.empty();
		}
		return Optional.of(rows.get(0));
	}

	/**
	 * CXR Assessment: the doctor's reading replaces the X-ray's result. The AI's confidence is cleared, as it no
	 * longer matches the result; raw_response_json and created_date are kept. Marked to be sent to the camp.
	 */
	public int overwriteXrayResult(Long resultID, String resultSummary, boolean tbPresence, String outcome,
			String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("resultID", resultID);
		params.put("summary", resultSummary);
		params.put("tbPresence", tbPresence);
		params.put("outcome", outcome);
		params.put("by", by);
		return jdbc.update("""
				UPDATE tb_diagnostic_result
				   SET result_summary = :summary, tb_presence = :tbPresence, tb_confidence = NULL,
				       clinical_assessment_result = :outcome, modified_by = :by, last_mod_date = NOW(),
				       DownSynced = CASE WHEN DownSynced = 'P' THEN 'U' ELSE DownSynced END
				 WHERE id = :resultID
				""", params);
	}

	/**
	 * CXR Assessment of an X-ray order with no result row yet (a government X-ray waiting for its result): creates
	 * the row with the doctor's reading, filled as FLW-API fills a manual entry. Down-sync sends it to the order's
	 * camp (vanID). vanSerialNo and the synced date stay empty: the camp then inserts the row as a new one, and its
	 * acknowledgement fills vanSerialNo here (a vanSerialNo set on central could match another row of that camp).
	 * The device is left empty.
	 */
	public int insertXrayResult(LatestXrayOrder order, Long beneficiaryID, String resultSummary, boolean tbPresence,
			String outcome, String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("orderID", order.getOrderID());
		params.put("externalOrderID", order.getExternalOrderID());
		params.put("beneficiaryID", beneficiaryID);
		params.put("summary", resultSummary);
		params.put("tbPresence", tbPresence);
		params.put("outcome", outcome);
		params.put("by", by);
		params.put("vanID", order.getVanID());
		params.put("parkingPlaceID", order.getParkingPlaceID());
		return jdbc.update("""
				INSERT INTO tb_diagnostic_result
				       (diagnostic_order_id, external_order_id, result_type, beneficiary_id, provider_status,
				        result_summary, tb_presence, clinical_assessment_result, created_by, created_date,
				        modified_by, last_mod_date, deleted, vanID, parkingPlaceID)
				VALUES (:orderID, :externalOrderID, 'XRAY_CHEST', :beneficiaryID, 'COMPLETED',
				        :summary, :tbPresence, :outcome, :by, NOW(),
				        :by, NOW(), 0, :vanID, :parkingPlaceID)
				""", params);
	}

	/** CXR Assessment: the X-ray order is completed (when it is not already) and marked to be sent to the camp. */
	public int completeXrayOrder(Long orderID, String by) {
		Map<String, Object> params = new HashMap<>();
		params.put("orderID", orderID);
		params.put("by", by);
		return jdbc.update("""
				UPDATE tb_diagnostic_order
				   SET status = 'COMPLETED', modified_by = :by, last_mod_date = NOW(),
				       DownSynced = CASE WHEN DownSynced = 'P' THEN 'U' ELSE DownSynced END
				 WHERE id = :orderID
				   AND (status IS NULL OR status <> 'COMPLETED')
				""", params);
	}
}
