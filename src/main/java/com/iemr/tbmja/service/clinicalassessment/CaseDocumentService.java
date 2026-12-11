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

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.DOCUMENT_LINK_MINUTES;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDownloadResponse;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.BeneficiaryDetailsRepo;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.StoredDocument;

/**
 * Download links for the test documents of a case (X-ray image, CAD report, NAAT reports). The file stays in the
 * private S3 bucket; the caller gets a link that works for {@value
 * com.iemr.tbmja.constants.ClinicalAssessmentConstants#DOCUMENT_LINK_MINUTES} minutes.
 */
@Service
public class CaseDocumentService {

    private static final Logger logger = LoggerFactory.getLogger(CaseDocumentService.class);

    static final String DOCUMENT_NOT_FOUND = "Document not found.";
    static final String NOT_AVAILABLE = "This document has not reached the server yet. Please try again later.";

    private final CaseAccessService caseAccessService;
    private final BeneficiaryDetailsRepo repo;
    private final DocumentLinkSigner signer;

    public CaseDocumentService(CaseAccessService caseAccessService, BeneficiaryDetailsRepo repo,
                               DocumentLinkSigner signer) {
        this.caseAccessService = caseAccessService;
        this.repo = repo;
        this.signer = signer;
    }

    /**
     * A link to one document of the case's beneficiary. 404 when the case is not visible to the caller, the
     * document does not exist, or it belongs to another beneficiary; 404 with a "not reached the server yet"
     * message while the file is not in S3 (or S3 is not configured).
     */
    public DocumentDownloadResponse link(Integer userID, Long caseID, Long documentID) {
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        StoredDocument document = documentOf(c, documentID)
                .orElseThrow(() -> new NotFoundException(DOCUMENT_NOT_FOUND));
        if (document.getS3Key() == null || !signer.configured()) {
            throw new NotFoundException(NOT_AVAILABLE);
        }

        Duration validFor = Duration.ofMinutes(DOCUMENT_LINK_MINUTES);
        String url = signer.link(document.getS3Key(), validFor);
        logger.info("Document link: caseID={}, documentID={}, userID={}", caseID, documentID, userID);
        return new DocumentDownloadResponse(document.getDocumentID(), document.getDocumentType(),
                document.getContentType(), document.getFileName(), url, validFor.toSeconds());
    }

    /**
     * The document, when it exists and belongs to the case's beneficiary; empty otherwise (another person's
     * document must look like a missing one).
     */
    public Optional<StoredDocument> documentOf(ClinicalAssessmentCase c, Long documentID) {
        Long beneficiaryID = beneficiaryIDOf(c);
        if (beneficiaryID == null) {
            return Optional.empty();
        }
        return repo.findDocument(documentID).filter(d -> Objects.equals(d.getBeneficiaryID(), beneficiaryID));
    }

    /** The case's AMRIT ID; read from the registration when the case does not have it yet. */
    public Long beneficiaryIDOf(ClinicalAssessmentCase c) {
        if (c.getBeneficiaryID() != null) {
            return c.getBeneficiaryID();
        }
        return repo.findProfile(c.getBenRegID()).map(p -> p.getBeneficiaryID()).orElse(null);
    }
}
