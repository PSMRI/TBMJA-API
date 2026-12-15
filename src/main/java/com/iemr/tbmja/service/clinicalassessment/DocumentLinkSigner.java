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
package com.iemr.tbmja.service.clinicalassessment;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/** Makes a short-lived link to one object in the private documents bucket. Nothing is downloaded here. */
@Component
public class DocumentLinkSigner {

	private final S3Presigner presigner;
	private final String bucket;

	public DocumentLinkSigner(S3Presigner presigner, @Value("${diagnostic.documents.s3.bucket:}") String bucket) {
		this.presigner = presigner;
		// trimmed as DocumentStoreService trims it, so streamed images and signed links use the same bucket
		this.bucket = bucket == null ? "" : bucket.trim();
	}

	/** True when a bucket is set; otherwise no link can be made. */
	public boolean configured() {
		return !bucket.isBlank();
	}

	public String link(String s3Key, Duration validFor) {
		GetObjectRequest object = GetObjectRequest.builder().bucket(bucket).key(s3Key).build();
		return presigner.presignGetObject(
				GetObjectPresignRequest.builder().signatureDuration(validFor).getObjectRequest(object).build())
				.url().toString();
	}
}
