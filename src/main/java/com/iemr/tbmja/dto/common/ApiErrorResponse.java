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
package com.iemr.tbmja.dto.common;

import java.time.Instant;

import org.springframework.http.HttpStatus;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Body of every failed response, sent with the matching HTTP status (400, 401, 403, 404, 409, 500...).
 * {@code message} is safe to show on the screen; internal details are only logged.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiErrorResponse {

	private boolean success;

	private int status;

	private String error;

	private String message;

	private String path;

	private Instant timestamp;

	public static ApiErrorResponse of(HttpStatus status, String message, String path) {
		return new ApiErrorResponse(false, status.value(), status.getReasonPhrase(), message, path, Instant.now());
	}
}
