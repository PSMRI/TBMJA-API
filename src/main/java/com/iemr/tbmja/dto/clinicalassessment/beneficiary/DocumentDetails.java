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
package com.iemr.tbmja.dto.clinicalassessment.beneficiary;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A document of a device order (tb_diagnostic_document): the X-ray image, the CAD (AI) report, or an MTB /
 * MTB_PLUS / MDR_RIF report.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentDetails {

	/** pass to GET /clinicalAssessment/case/{caseID}/documents/{documentID} for a download link */
	private Long documentID;

	/** XRAY_CHEST (image), XRAY_CHEST_ANNOTATED, CAD, MTB_REPORT, MTB_PLUS_REPORT or MDR_RIF_REPORT */
	private String documentType;

	/** PRIMARY_CAPTURE (the image itself) or REPORT */
	private String assetType;

	private String contentType;

	private String fileName;

	private LocalDateTime createdOn;

	/** true when the file has reached the central store and can be downloaded */
	private boolean available;
}
