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

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The markings on the X-ray, sent with the assessment's Save Draft and Submit (one item of {@code cxrAnnotations}, per image). It holds the
 * full set: it replaces what the draft had, and an empty list removes the markings.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CxrAnnotationRequest {

	/** The X-ray image the markings are on: its document ID (tb_diagnostic_document.id). */
	@NotNull(message = "cxrAnnotations.imageID is required.")
	private Long imageID;

	@Valid
	private DicomReference dicom;

	/** Optional note of this set. */
	@Size(max = 200, message = "cxrAnnotations.note can be at most 200 characters.")
	private String note;

	@NotNull(message = "cxrAnnotations.annotations is required (send an empty list to remove the markings).")
	@Size(max = 100, message = "At most 100 annotations can be saved on one image.")
	private List<@Valid @NotNull(message = "An annotation cannot be empty.") AnnotationItem> annotations;
}
