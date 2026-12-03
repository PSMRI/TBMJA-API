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

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.BeneficiaryDetailsResponse;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ChiefComplaintDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceOrderDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.OpdVisitDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.PrescribedDrugDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.PrescriptionDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ProfileDetails;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.BeneficiaryDetailsRepo;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceOrderRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.OpdVisitRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitChild;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitSummary;


/**
 * Everything Stop TB holds about the beneficiary of a case, for the case screen. View only: nothing is locked
 * or changed. The case must belong to one of the caller's camps, otherwise it is "not found".
 */
@Service
public class BeneficiaryDetailsService {

    static final String VISIT_NOT_FOUND = "Visit not found for this beneficiary.";

    private final CaseAccessService caseAccessService;
    private final BeneficiaryDetailsRepo repo;

    public BeneficiaryDetailsService(CaseAccessService caseAccessService, BeneficiaryDetailsRepo repo) {
        this.caseAccessService = caseAccessService;
        this.repo = repo;
    }

    /**
     * The beneficiary's details for one visit. The visit-based lists hold only the rows of {@code visitCode}; when it
     * is not sent, the newest Stop TB visit (t_benvisitdetail) is used. The profile and the visits list are never filtered. 404
     * when the case is not visible, or when the visit asked for has no records of this beneficiary.
     */
    public BeneficiaryDetailsResponse details(Integer userID, Long caseID, Long visitCode, LocalDate today) {
        ClinicalAssessmentCase c = caseAccessService.visibleCase(userID, caseID);
        Long benRegID = c.getBenRegID();

        // 1. Profile: not visit-based.
        ProfileDetails profile = null;
        Optional<ProfileDetails> storedProfile = repo.findProfile(benRegID);
        if (storedProfile.isPresent()) {
            profile = withNameAndAge(storedProfile.get(), today);
        }

        // 2. The AMRIT ID: from the case, else from the registration (device records are stored by it).
        Long amritID = c.getBeneficiaryID();
        if (amritID == null && profile != null) {
            amritID = profile.getBeneficiaryID();
        }

        // 3. Whether the caller may edit: only the doctor holding the review (as on the case screen).
        boolean draftEditable = c.getStatus() == CaseStatus.IN_REVIEW && userID != null
                && userID.equals(c.getLockedBy());

        // 4. All the visits (for the picker); the one to show is the one asked for, else the newest.
        List<VisitSummary> visits = repo.findStopTbVisits(benRegID);
        Long chosenVisit = visitCode;
        if (chosenVisit == null && !visits.isEmpty()) {
            chosenVisit = visits.get(0).getVisitCode();
        }
        if (chosenVisit == null) {
            return new BeneficiaryDetailsResponse(caseID, null, draftEditable, visits, profile, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }

        // 5. A visit the UI asked for must be one of this beneficiary's visits.
        if (visitCode != null && !repo.visitHasRecords(benRegID, amritID, visitCode)) {
            throw new NotFoundException(VISIT_NOT_FOUND);
        }

        // 6. The visit-based lists of that visit.
        return new BeneficiaryDetailsResponse(caseID, chosenVisit, draftEditable, visits, profile,
                repo.findScreenings(benRegID, chosenVisit),
                repo.findGeneralExaminations(benRegID, chosenVisit),
                repo.findVitals(benRegID, chosenVisit),
                repo.findAnthropometry(benRegID, chosenVisit),
                opdVisits(benRegID, chosenVisit, c.getProviderServiceMapID()),
                repo.findOpdNotes(benRegID, chosenVisit),
                deviceOrders(amritID, chosenVisit),
                repo.findTbSuspected(benRegID, amritID, chosenVisit),
                repo.findTbConfirmed(benRegID, amritID, chosenVisit));
    }

    /** The beneficiary's date of birth from registration; null when unknown. */
    public LocalDate dateOfBirth(Long benRegID) {
        return repo.findProfile(benRegID).map(ProfileDetails::getDateOfBirth).orElse(null);
    }

    /**
     * True when the visit has records of the case's beneficiary (the same check as the {@code visitCode} of
     * {@link #details}). Used by the assessment form, which must name the visit it assesses.
     */
    public boolean isVisitOf(ClinicalAssessmentCase c, Long visitCode) {
        Long amritID = c.getBeneficiaryID();
        if (amritID == null) {
            amritID = repo.findProfile(c.getBenRegID()).map(p -> p.getBeneficiaryID()).orElse(null);
        }
        return repo.visitHasRecords(c.getBenRegID(), amritID, visitCode);
    }

    /** The profile with its full name and age filled in (the same rules as the case card). */
    static ProfileDetails withNameAndAge(ProfileDetails p, LocalDate today) {
        String fullName = CaseListService.fullName(p.getFirstName(), p.getMiddleName(), p.getLastName());
        Integer age = CaseListService.ageInYears(p.getDateOfBirth(), today);
        return new ProfileDetails(p.getBenRegID(), p.getBeneficiaryID(), p.getNikshayID(), p.getTitle(),
                p.getFirstName(), p.getMiddleName(), p.getLastName(), fullName, p.getGender(), p.getDateOfBirth(), age,
                p.getMaritalStatus(), p.getFatherName(), p.getMotherName(), p.getSpouseName(),
                p.getHeadOfFamilyRelation(), p.getEducation(), p.getOccupation(), p.getReligion(), p.getCommunity(),
                p.getResidentialArea(), p.getPreferredPhone(), p.getOtherPhones(), p.getEmail(), p.getCurrentAddress(),
                p.getPermanentAddress(), p.getRegisteredOn());
    }

    /** OPD visits of the case's service line for one visit code, each with its complaints, drugs and prescriptions. */
    private List<OpdVisitDetails> opdVisits(Long benRegID, Long visitCode, Integer providerServiceMapID) {
        List<OpdVisitRow> visits = repo.findOpdVisits(benRegID, visitCode, providerServiceMapID);
        if (visits.isEmpty()) {
            return List.of();
        }

        List<Long> visitIDs = new ArrayList<>();
        for (OpdVisitRow visit : visits) {
            visitIDs.add(visit.getBenVisitID());
        }
        Map<Long, List<ChiefComplaintDetails>> complaintsByVisit = groupByVisit(repo.findChiefComplaints(visitIDs));
        Map<Long, List<PrescribedDrugDetails>> drugsByVisit = groupByVisit(repo.findPrescribedDrugs(visitIDs));
        Map<Long, List<PrescriptionDetails>> prescriptionsByVisit = groupByVisit(repo.findPrescriptions(visitIDs));

        List<OpdVisitDetails> result = new ArrayList<>();
        for (OpdVisitRow visit : visits) {
            Long id = visit.getBenVisitID();
            result.add(new OpdVisitDetails(id, visit.getVisitDate(), visit.getVisitNo(), visit.getVisitCode(),
                    visit.getVisitReason(), visit.getVisitCategory(),
                    complaintsByVisit.getOrDefault(id, List.of()),
                    drugsByVisit.getOrDefault(id, List.of()),
                    prescriptionsByVisit.getOrDefault(id, List.of())));
        }
        return result;
    }

    /**
     * Device orders of one visit code, each with its results and documents. None without an AMRIT ID (orders are
     * stored by it).
     */
    private List<DeviceOrderDetails> deviceOrders(Long amritID, Long visitCode) {
        if (amritID == null) {
            return List.of();
        }
        List<DeviceOrderRow> orders = repo.findDeviceOrders(amritID, visitCode);
        if (orders.isEmpty()) {
            return List.of();
        }

        // Results are linked to their order by the order's external ID.
        List<String> externalOrderIDs = new ArrayList<>();
        for (DeviceOrderRow order : orders) {
            if (order.getExternalOrderID() != null && !externalOrderIDs.contains(order.getExternalOrderID())) {
                externalOrderIDs.add(order.getExternalOrderID());
            }
        }
        Map<String, List<DeviceResultDetails>> resultsByOrder = new HashMap<>();
        if (!externalOrderIDs.isEmpty()) {
            for (DeviceResultRow row : repo.findDeviceResults(externalOrderIDs)) {
                resultsByOrder.computeIfAbsent(row.getExternalOrderID(), k -> new ArrayList<>()).add(row.getResult());
            }
        }

        Map<Long, List<DocumentDetails>> documentsByOrder = documentsByOrder(orders, repo.findDocuments(amritID));

        List<DeviceOrderDetails> result = new ArrayList<>();
        for (DeviceOrderRow order : orders) {
            List<DeviceResultDetails> results = List.of();
            if (order.getExternalOrderID() != null) {
                results = resultsByOrder.getOrDefault(order.getExternalOrderID(), List.of());
            }
            List<DocumentDetails> documents = documentsByOrder.getOrDefault(order.getOrderID(), List.of());
            result.add(new DeviceOrderDetails(order.getOrderID(), order.getExternalOrderID(), order.getOrderType(),
                    order.getStatus(), order.getProvider(), order.getVanID(), order.getVisitCode(),
                    order.getOrderedOn(), order.getReasonToClose(), order.getErrorMessage(), results, documents));
        }
        return result;
    }

    /**
     * Puts each document under its order (the map key is the order's row ID):
     * <ul>
     * <li>a document with an {@code external_order_id} goes under the order with that external ID;</li>
     * <li>an older document with only {@code diagnostic_order_id} (the order's row ID) goes under that order,
     * but only when the test also matches, because row IDs from different camps can repeat;</li>
     * <li>a document that matches no order of the beneficiary is left out.</li>
     * </ul>
     */
    static Map<Long, List<DocumentDetails>> documentsByOrder(List<DeviceOrderRow> orders, List<DocumentRow> documents) {
        Map<String, DeviceOrderRow> orderByExternalID = new HashMap<>();
        Map<Long, DeviceOrderRow> orderByRowID = new HashMap<>();
        for (DeviceOrderRow order : orders) {
            if (order.getExternalOrderID() != null) {
                orderByExternalID.putIfAbsent(order.getExternalOrderID(), order);
            }
            orderByRowID.putIfAbsent(order.getOrderID(), order);
        }

        Map<Long, List<DocumentDetails>> result = new HashMap<>();
        for (DocumentRow document : documents) {
            DeviceOrderRow order = null;
            if (document.getExternalOrderID() != null) {
                order = orderByExternalID.get(document.getExternalOrderID());
            } else if (document.getDiagnosticOrderID() != null) {
                DeviceOrderRow candidate = orderByRowID.get(document.getDiagnosticOrderID());
                if (candidate != null && sameTest(candidate.getOrderType(), document.getOrderType())) {
                    order = candidate;
                }
            }
            if (order != null) {
                result.computeIfAbsent(order.getOrderID(), k -> new ArrayList<>()).add(document.getDocument());
            }
        }
        return result;
    }

    /** The document's test belongs to the order: the same type, or an MDR_RIF report of an MTB / MTB_PLUS order. */
    private static boolean sameTest(String orderType, String documentOrderType) {
        if (documentOrderType == null || documentOrderType.equals(orderType)) {
            return true;
        }
        boolean mtbOrder = "MTB".equals(orderType) || "MTB_PLUS".equals(orderType);
        return "MDR_RIF".equals(documentOrderType) && mtbOrder;
    }

    /** Groups the rows of an OPD visit's child table (complaints, drugs, prescriptions) by visit. */
    private static <T> Map<Long, List<T>> groupByVisit(List<VisitChild<T>> rows) {
        Map<Long, List<T>> byVisit = new HashMap<>();
        for (VisitChild<T> row : rows) {
            byVisit.computeIfAbsent(row.getBenVisitID(), k -> new ArrayList<>()).add(row.getValue());
        }
        return byVisit;
    }
}
