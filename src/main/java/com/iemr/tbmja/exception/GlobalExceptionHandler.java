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
package com.iemr.tbmja.exception;

import java.util.Set;
import java.util.TreeSet;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.iemr.tbmja.dto.common.ApiErrorResponse;

import jakarta.servlet.http.HttpServletRequest;

/** Turns every exception from a controller into an {@link ApiErrorResponse} with the right HTTP status. */
@RestControllerAdvice
public class GlobalExceptionHandler {
	private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(ApiException.class)
	public ResponseEntity<ApiErrorResponse> handleApiException(ApiException e, HttpServletRequest request) {
		logger.info("{} {} refused with {}: {}", request.getMethod(), request.getRequestURI(), e.getStatus().value(),
				e.getMessage());
		return error(e.getStatus(), e.getMessage(), request);
	}

	/** 400: a field of the request body failed validation; the messages of all failed fields, joined. */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiErrorResponse> handleInvalidBody(MethodArgumentNotValidException e,
			HttpServletRequest request) {
		// Every problem once, in a fixed order, joined into one message.
		Set<String> problems = new TreeSet<>();
		for (FieldError fieldError : e.getBindingResult().getFieldErrors()) {
			problems.add(fieldError.getDefaultMessage());
		}
		String message = problems.isEmpty() ? "Invalid request." : String.join(" ", problems);
		return error(HttpStatus.BAD_REQUEST, message, request);
	}

	/** 400: the body is missing, is not valid JSON, or has a value of the wrong type (e.g. an unknown tab). */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiErrorResponse> handleUnreadableBody(HttpMessageNotReadableException e,
			HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "Invalid request body.", request);
	}

	/** 400: a query or path parameter has the wrong type (e.g. vanID=abc). */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e,
			HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "Invalid value for " + e.getName() + ".", request);
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiErrorResponse> handleNotFound(NoResourceFoundException e, HttpServletRequest request) {
		return error(HttpStatus.NOT_FOUND, "No API at this path.", request);
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException e,
			HttpServletRequest request) {
		return error(HttpStatus.METHOD_NOT_ALLOWED, "Method " + e.getMethod() + " is not supported here.", request);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception e, HttpServletRequest request) {
		logger.error("{} {} failed", request.getMethod(), request.getRequestURI(), e);
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Please try again.", request);
	}

	private static ResponseEntity<ApiErrorResponse> error(HttpStatus status, String message,
			HttpServletRequest request) {
		return ResponseEntity.status(status).body(ApiErrorResponse.of(status, message, request.getRequestURI()));
	}
}
