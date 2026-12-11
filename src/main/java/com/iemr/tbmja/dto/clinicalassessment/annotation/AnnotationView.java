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

import com.fasterxml.jackson.databind.JsonNode;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One saved marking on the X-ray, as returned: what the viewer sent plus who drew it and when. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationView {

	/** The viewer's own id of the marking. */
	private String id;

	private String tool;

	private String comment;

	/** The doctor who drew or last changed this marking. */
	private Integer authorUserID;

	private String author;

	/** When this marking was drawn or last changed. */
	private LocalDateTime updatedAt;

	/** The viewer's shape object, exactly as it was sent. */
	private JsonNode shape;
}
