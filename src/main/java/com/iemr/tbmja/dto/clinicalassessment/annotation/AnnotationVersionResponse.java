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
package com.iemr.tbmja.dto.clinicalassessment.annotation;

import java.time.LocalDateTime;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The markings on an X-ray for one assessment (or one submitted version), with who drew each one. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationVersionResponse {

	/** The case of the request. */
	private Long caseID;

	/** The X-ray image (tb_diagnostic_document.id). */
	private Long imageID;

	/** The image's version number; null while the assessment is a draft, or when nothing is submitted yet. */
	private Integer versionNo;

	/** The last draft save, or the submit time. */
	private LocalDateTime lastSavedAt;

	/** The doctor who saved the draft last, or submitted it. */
	private String savedBy;

	private String note;

	private DicomReference dicom;

	/** The markings, in the order they were sent; empty when none. */
	private List<AnnotationView> annotations;
}
