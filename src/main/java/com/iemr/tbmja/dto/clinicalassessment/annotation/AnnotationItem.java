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

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One marking on the X-ray, in the request and in the response. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationItem {

	/** The viewer's own id of the marking, e.g. "a-1732957123456". */
	@NotBlank(message = "Each annotation needs an id.")
	@Size(max = 100, message = "An annotation id can be at most 100 characters.")
	private String id;

	/** The viewer tool, e.g. RectangleROI, ArrowAnnotate, EllipticalROI, Length, Angle. */
	@NotBlank(message = "Each annotation needs a tool.")
	@Size(max = 50, message = "An annotation tool can be at most 50 characters.")
	private String tool;

	@Size(max = 500, message = "An annotation comment can be at most 500 characters.")
	private String comment;

	/** The viewer's shape object (annotationUID, metadata, data). Stored and returned exactly as sent. */
	@NotNull(message = "Each annotation needs a shape.")
	private JsonNode shape;
}
