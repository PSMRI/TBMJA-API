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
package com.iemr.tbmja.repo.iemr;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.dto.clinicalassessment.beneficiary.AddressDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.AnthropometryDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ChiefComplaintDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.GeneralExaminationDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.OpdNoteDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.PrescribedDrugDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.PrescriptionDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ProfileDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.ScreeningDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.TbConfirmedDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.TbSuspectedDetails;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitSummary;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VitalsDetails;
import com.iemr.tbmja.service.clinicalassessment.listing.rules.ResultValues;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceOrderRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DeviceResultRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.DocumentRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.StoredDocument;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.OpdVisitRow;
import com.iemr.tbmja.dto.clinicalassessment.beneficiary.VisitChild;

/**
 * Read queries of the beneficiary details API: everything Stop TB holds about one beneficiary. db_identity is
 * read on the same connection. Every list is newest first and leaves out deleted rows. The
 * visit-based lists (all but the profile, the visits list and documents) return only the rows of one visit code.
 */
@Repository
public class BeneficiaryDetailsRepo {



	private final NamedParameterJdbcTemplate jdbc;

	public BeneficiaryDetailsRepo(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Registration details and addresses, through the newest identity mapping of the beneficiary.
	 * A beneficiary registered on an MMU van keeps the van's own row numbers in the mapping
	 * (BenDetailsId, BenAddressId, BenContactsId); on this server those rows carry them as VanSerialNo
	 * with the same VanID. So each row is looked up by VanSerialNo + VanID first, and by its own ID
	 * only when there is no such row (beneficiaries registered on this server or in the app).
	 */
	public Optional<ProfileDetails> findProfile(Long benRegID) {
		List<ProfileDetails> rows = jdbc.query("""
				SELECT rm.BenRegId, rm.BeneficiaryID, d.nikshayId, d.Title, d.FirstName, d.MiddleName, d.LastName,
				       d.Gender, d.DOB, d.MaritalStatus, d.FatherName, d.MotherName, d.SpouseName,
				       d.HeadofFamily_Relation, d.education, d.occupation, d.religion, d.community,
				       d.residentialArea, d.CreatedDate,
				       ct.PreferredPhoneNum, ct.PhoneNum1, ct.PhoneNum2, ct.PhoneNum3, ct.PhoneNum4, ct.PhoneNum5,
				       ct.EmailId,
				       a.CurrAddrLine1, a.CurrAddrLine2, a.CurrAddrLine3, a.CurrVillage, a.CurrSubDistrict,
				       a.CurrDistrict, a.CurrState, a.CurrPinCode,
				       a.PermAddrLine1, a.PermAddrLine2, a.PermAddrLine3, a.PermVillage, a.PermSubDistrict,
				       a.PermDistrict, a.PermState, a.PermPinCode
				  FROM db_identity.m_beneficiaryregidmapping rm
				  LEFT JOIN db_identity.i_beneficiarymapping m
				         ON m.BenMapId = (SELECT MAX(m2.BenMapId) FROM db_identity.i_beneficiarymapping m2
				                           WHERE m2.BenRegId = rm.BenRegId AND m2.Deleted = false)
				  LEFT JOIN db_identity.i_beneficiarydetails d
				         ON d.BeneficiaryDetailsId = COALESCE(
				              (SELECT MAX(x.BeneficiaryDetailsId) FROM db_identity.i_beneficiarydetails x
				                WHERE x.VanSerialNo = m.BenDetailsId AND x.VanID = m.VanID),
				              (SELECT y.BeneficiaryDetailsId FROM db_identity.i_beneficiarydetails y
				                WHERE y.BeneficiaryDetailsId = m.BenDetailsId AND y.CreatedBy = m.CreatedBy))
				  LEFT JOIN db_identity.i_beneficiaryaddress a
				         ON a.BenAddressID = COALESCE(
				              (SELECT MAX(x.BenAddressID) FROM db_identity.i_beneficiaryaddress x
				                WHERE x.VanSerialNo = m.BenAddressId AND x.VanID = m.VanID),
				              (SELECT y.BenAddressID FROM db_identity.i_beneficiaryaddress y
				                WHERE y.BenAddressID = m.BenAddressId AND y.CreatedBy = m.CreatedBy))
				  LEFT JOIN db_identity.i_beneficiarycontacts ct
				         ON ct.BenContactsID = COALESCE(
				              (SELECT MAX(x.BenContactsID) FROM db_identity.i_beneficiarycontacts x
				                WHERE x.VanSerialNo = m.BenContactsId AND x.VanID = m.VanID),
				              (SELECT y.BenContactsID FROM db_identity.i_beneficiarycontacts y
				                WHERE y.BenContactsID = m.BenContactsId AND y.CreatedBy = m.CreatedBy))
				 WHERE rm.BenRegId = :benRegID
				""", Map.of("benRegID", benRegID), (rs, i) -> {
			List<String> otherPhones = new ArrayList<>();
			for (String column : List.of("PhoneNum1", "PhoneNum2", "PhoneNum3", "PhoneNum4", "PhoneNum5")) {
				String phone = text(rs, column);
				if (phone != null && !phone.equals(text(rs, "PreferredPhoneNum")) && !otherPhones.contains(phone)) {
					otherPhones.add(phone);
				}
			}
			LocalDateTime dob = dateTime(rs, "DOB");
			return new ProfileDetails(rs.getLong("BenRegId"), longValue(rs, "BeneficiaryID"), text(rs, "nikshayId"),
					text(rs, "Title"), text(rs, "FirstName"), text(rs, "MiddleName"), text(rs, "LastName"), null,
					text(rs, "Gender"), dob == null ? null : dob.toLocalDate(), null, text(rs, "MaritalStatus"),
					text(rs, "FatherName"), text(rs, "MotherName"), text(rs, "SpouseName"),
					text(rs, "HeadofFamily_Relation"), text(rs, "education"), text(rs, "occupation"),
					text(rs, "religion"), text(rs, "community"), text(rs, "residentialArea"),
					text(rs, "PreferredPhoneNum"), otherPhones, text(rs, "EmailId"),
					address(rs, "Curr"), address(rs, "Perm"), dateTime(rs, "CreatedDate"));
		});
		return rows.stream().findFirst();
	}

	/**
	 * The beneficiary's Stop TB visits (t_benvisitdetail, one row per person per day, shared by screening, exams,
	 * OPD, TB suspected / confirmed and diagnostic orders), newest first. Visits of other programmes (ANC, NCD...)
	 * and visits without a visit code are skipped. The first one is the visit the beneficiary API shows when none
	 * is asked for.
	 */
	public List<VisitSummary> findStopTbVisits(Long benRegID) {
		return jdbc.query("""
				SELECT b.VisitCode, MAX(COALESCE(b.VisitDateTime, b.CreatedDate)) AS visit_date, MAX(b.VanID) AS vanID
				  FROM t_benvisitdetail b
				 WHERE b.BeneficiaryRegID = :benRegID AND b.VisitCategory = 'Stop TB' AND b.VisitCode IS NOT NULL
				   AND (b.Deleted IS NULL OR b.Deleted = 0)
				 GROUP BY b.VisitCode
				 ORDER BY visit_date DESC, MAX(b.BenVisitID) DESC
				""", Map.of("benRegID", benRegID), (rs, i) -> new VisitSummary(rs.getLong("VisitCode"),
				dateTime(rs, "visit_date"), integer(rs, "vanID")));
	}

	/**
	 * True when the visit has at least one record of the beneficiary in a visit-based table (the tables the
	 * beneficiary API filters by visit). Device orders are stored by AMRIT ID; TB suspected and confirmed by either ID.
	 */
	public boolean visitHasRecords(Long benRegID, Long beneficiaryID, Long visitCode) {
		Boolean found = jdbc.queryForObject("""
				SELECT EXISTS (
				       SELECT 1 FROM tb_screening s
				        WHERE s.ben_reg_id = :benRegID AND s.visitCode = :visitCode
				          AND (s.deleted IS NULL OR s.deleted = 0)
				       UNION ALL
				       SELECT 1 FROM tb_stoptb_general_examination e
				        WHERE e.beneficiary_reg_id = :benRegID AND e.visitCode = :visitCode
				          AND (e.deleted IS NULL OR e.deleted = 0)
				       UNION ALL
				       SELECT 1 FROM t_phy_vitals v
				        WHERE v.BeneficiaryRegID = :benRegID AND v.VisitCode = :visitCode
				          AND (v.Deleted IS NULL OR v.Deleted = 0)
				       UNION ALL
				       SELECT 1 FROM t_phy_anthropometry a
				        WHERE a.BeneficiaryRegID = :benRegID AND a.VisitCode = :visitCode
				          AND (a.Deleted IS NULL OR a.Deleted = 0)
				       UNION ALL
				       SELECT 1 FROM t_benvisitdetail b
				        WHERE b.BeneficiaryRegID = :benRegID AND b.VisitCode = :visitCode
				          AND (b.Deleted IS NULL OR b.Deleted = 0)
				       UNION ALL
				       SELECT 1 FROM tb_stoptb_general_opd o
				        WHERE o.ben_reg_id = :benRegID AND o.visitCode = :visitCode
				          AND (o.deleted IS NULL OR o.deleted = 0)
				       UNION ALL
				       SELECT 1 FROM tb_diagnostic_order d
				        WHERE d.beneficiary_id = :beneficiaryID AND d.visitCode = :visitCode
				          AND (d.deleted IS NULL OR d.deleted = 0)
				       UNION ALL
				       SELECT 1 FROM tb_suspected t
				        WHERE (t.benRegID = :benRegID OR t.ben_id = :beneficiaryID) AND t.visitCode = :visitCode
				       UNION ALL
				       SELECT 1 FROM tb_confirmed_cases c
				        WHERE (c.benRegID = :benRegID OR c.ben_id = :beneficiaryID) AND c.visitCode = :visitCode
				)
				""", ids(benRegID, beneficiaryID).addValue("visitCode", visitCode), Boolean.class);
		return Boolean.TRUE.equals(found);
	}

	public List<ScreeningDetails> findScreenings(Long benRegID, Long visitCode) {
		return jdbc.query("""
				SELECT s.id, COALESCE(s.visit_date, s.createdDate) AS visit_date, s.vanID, s.visitCode,
				       s.sympotomatic, s.cough_check, s.fever_check, s.blood_check, s.weight_check, s.sweats_check,
				       s.rise_of_fever, s.loss_of_appetite, s.chest_pain, s.shortness_of_breath, s.fatigue,
				       s.failure_to_gain_weight, s.decreased_activity_or_playfulness, s.others, s.OtherSymptomsDetails,
				       s.history_check,
				       s.history_of_tb_in_last_five_yrs, s.drugs_check, s.family_check, s.contact_with_tb_patient,
				       s.tobacco_user, s.diabetic, s.key_population_risk_factors, s.hiv_status,
				       s.referred_for_digital_chest_xray, s.referred_for_sputum_collection,
				       s.sputum_sample_submitted_at, s.recommended_for_truenat, s.recommended_for_liquid_culture,
				       s.test_denial_reasons
				  FROM tb_screening s
				 WHERE s.ben_reg_id = :benRegID AND s.visitCode = :visitCode AND (s.deleted IS NULL OR s.deleted = 0)
				 ORDER BY COALESCE(s.visit_date, s.createdDate) DESC, s.id DESC
				""", Map.of("benRegID", benRegID, "visitCode", visitCode), (rs, i) -> new ScreeningDetails(rs.getLong("id"),
				dateTime(rs, "visit_date"), integer(rs, "vanID"), longValue(rs, "visitCode"), text(rs, "sympotomatic"),
				bool(rs, "cough_check"), bool(rs, "fever_check"), bool(rs, "blood_check"), bool(rs, "weight_check"),
				bool(rs, "sweats_check"), bool(rs, "rise_of_fever"), bool(rs, "loss_of_appetite"),
				bool(rs, "chest_pain"), bool(rs, "shortness_of_breath"), bool(rs, "fatigue"),
				bool(rs, "failure_to_gain_weight"), bool(rs, "decreased_activity_or_playfulness"), bool(rs, "others"),
				text(rs, "OtherSymptomsDetails"),
				bool(rs, "history_check"), bool(rs, "history_of_tb_in_last_five_yrs"), bool(rs, "drugs_check"),
				bool(rs, "family_check"), bool(rs, "contact_with_tb_patient"), bool(rs, "tobacco_user"),
				bool(rs, "diabetic"), text(rs, "key_population_risk_factors"), text(rs, "hiv_status"),
				bool(rs, "referred_for_digital_chest_xray"), bool(rs, "referred_for_sputum_collection"),
				text(rs, "sputum_sample_submitted_at"), bool(rs, "recommended_for_truenat"),
				bool(rs, "recommended_for_liquid_culture"), text(rs, "test_denial_reasons")));
	}

	public List<GeneralExaminationDetails> findGeneralExaminations(Long benRegID, Long visitCode) {
		return jdbc.query("""
				SELECT e.id, e.created_date, e.vanID, e.visitCode, e.pulse_rate, e.systolic_bp, e.diastolic_bp,
				       e.random_blood_sugar, e.pallor, e.icterus, e.lymphadenopathy, e.oedema, e.cyanosis, e.clubbing,
				       e.key_population_risk_factors, e.hiv_status, e.referral_to_hwc_needed
				  FROM tb_stoptb_general_examination e
				 WHERE e.beneficiary_reg_id = :benRegID AND e.visitCode = :visitCode AND (e.deleted IS NULL OR e.deleted = 0)
				 ORDER BY e.created_date DESC, e.id DESC
				""", Map.of("benRegID", benRegID, "visitCode", visitCode),
				(rs, i) -> new GeneralExaminationDetails(rs.getLong("id"),
				dateTime(rs, "created_date"), integer(rs, "vanID"), longValue(rs, "visitCode"),
				integer(rs, "pulse_rate"), integer(rs, "systolic_bp"), integer(rs, "diastolic_bp"),
				decimal(rs, "random_blood_sugar"), text(rs, "pallor"), text(rs, "icterus"), text(rs, "lymphadenopathy"),
				text(rs, "oedema"), text(rs, "cyanosis"), text(rs, "clubbing"), text(rs, "key_population_risk_factors"),
				text(rs, "hiv_status"), bool(rs, "referral_to_hwc_needed")));
	}

	public List<VitalsDetails> findVitals(Long benRegID, Long visitCode) {
		return jdbc.query("""
				SELECT v.ID, v.CreatedDate, v.BenVisitID, v.VisitCode, v.Temperature, v.PulseRate, v.RespiratoryRate,
				       v.SystolicBP_1stReading, v.DiastolicBP_1stReading, v.AverageSystolicBP, v.AverageDiastolicBP,
				       v.BloodPressureStatus, v.BloodGlucose_Fasting, v.BloodGlucose_Random, v.rbs,
				       v.BloodGlucose_2hr_PP, v.DiabeticStatus, v.spo2, v.Hemoglobin
				  FROM t_phy_vitals v
				 WHERE v.BeneficiaryRegID = :benRegID AND v.VisitCode = :visitCode
				   AND (v.Deleted IS NULL OR v.Deleted = 0)
				 ORDER BY v.CreatedDate DESC, v.ID DESC
				""", Map.of("benRegID", benRegID, "visitCode", visitCode), (rs, i) -> {
			Double random = decimal(rs, "BloodGlucose_Random");
			return new VitalsDetails(rs.getLong("ID"), dateTime(rs, "CreatedDate"), longValue(rs, "BenVisitID"),
					longValue(rs, "VisitCode"), decimal(rs, "Temperature"), integer(rs, "PulseRate"),
					integer(rs, "RespiratoryRate"), integer(rs, "SystolicBP_1stReading"),
					integer(rs, "DiastolicBP_1stReading"), integer(rs, "AverageSystolicBP"),
					integer(rs, "AverageDiastolicBP"), text(rs, "BloodPressureStatus"),
					decimal(rs, "BloodGlucose_Fasting"), random != null ? random : decimal(rs, "rbs"),
					decimal(rs, "BloodGlucose_2hr_PP"), text(rs, "DiabeticStatus"), text(rs, "spo2"),
					decimal(rs, "Hemoglobin"));
		});
	}

	public List<AnthropometryDetails> findAnthropometry(Long benRegID, Long visitCode) {
		return jdbc.query("""
				SELECT a.ID, a.CreatedDate, a.BenVisitID, a.VisitCode, a.Weight_Kg, a.Height_cm, a.BMI,
				       a.HeadCircumference_cm, a.MidUpperArmCircumference_MUAC_cm, a.WaistCircumference_cm,
				       a.HipCircumference_cm, a.WaistHipRatio
				  FROM t_phy_anthropometry a
				 WHERE a.BeneficiaryRegID = :benRegID AND a.VisitCode = :visitCode
				   AND (a.Deleted IS NULL OR a.Deleted = 0)
				 ORDER BY a.CreatedDate DESC, a.ID DESC
				""", Map.of("benRegID", benRegID, "visitCode", visitCode), (rs, i) -> new AnthropometryDetails(rs.getLong("ID"),
				dateTime(rs, "CreatedDate"), longValue(rs, "BenVisitID"), longValue(rs, "VisitCode"),
				decimal(rs, "Weight_Kg"), decimal(rs, "Height_cm"), decimal(rs, "BMI"),
				decimal(rs, "HeadCircumference_cm"), decimal(rs, "MidUpperArmCircumference_MUAC_cm"),
				decimal(rs, "WaistCircumference_cm"), decimal(rs, "HipCircumference_cm"), decimal(rs, "WaistHipRatio")));
	}

	/** OPD visits of the beneficiary; only the Stop TB service line when {@code providerServiceMapID} is given. */
	public List<OpdVisitRow> findOpdVisits(Long benRegID, Long visitCode, Integer providerServiceMapID) {
		MapSqlParameterSource params = new MapSqlParameterSource("benRegID", benRegID).addValue("visitCode",
				visitCode);
		String serviceFilter = "";
		if (providerServiceMapID != null) {
			params.addValue("psm", providerServiceMapID);
			serviceFilter = " AND v.ProviderServiceMapID = :psm";
		}
		return jdbc.query("""
				SELECT v.BenVisitID, COALESCE(v.VisitDateTime, v.CreatedDate) AS visit_date, v.VisitNo, v.VisitCode,
				       v.VisitReason, v.VisitCategory
				  FROM t_benvisitdetail v
				 WHERE v.BeneficiaryRegID = :benRegID AND v.VisitCode = :visitCode
				   AND (v.Deleted IS NULL OR v.Deleted = 0)""" + serviceFilter + """

				 ORDER BY COALESCE(v.VisitDateTime, v.CreatedDate) DESC, v.BenVisitID DESC
				""", params, (rs, i) -> new OpdVisitRow(rs.getLong("BenVisitID"), dateTime(rs, "visit_date"),
				integer(rs, "VisitNo"), longValue(rs, "VisitCode"), text(rs, "VisitReason"), text(rs, "VisitCategory")));
	}

	public List<VisitChild<ChiefComplaintDetails>> findChiefComplaints(Collection<Long> benVisitIDs) {
		return jdbc.query("""
				SELECT c.BenVisitID, COALESCE(c.ChiefComplaint, c.SCTChiefComplaint) AS complaint, c.Duration,
				       c.UnitOfDuration, c.Description
				  FROM t_benchiefcomplaint c
				 WHERE c.BenVisitID IN (:ids) AND (c.Deleted IS NULL OR c.Deleted = 0)
				 ORDER BY c.ID
				""", Map.of("ids", benVisitIDs), (rs, i) -> new VisitChild<>(rs.getLong("BenVisitID"),
				new ChiefComplaintDetails(text(rs, "complaint"), integer(rs, "Duration"), text(rs, "UnitOfDuration"),
						text(rs, "Description"))));
	}

	public List<VisitChild<PrescribedDrugDetails>> findPrescribedDrugs(Collection<Long> benVisitIDs) {
		return jdbc.query("""
				SELECT d.BenVisitID, d.GenericDrugName, d.DrugTradeOrBrandName, d.DrugForm, d.DrugStrength, d.Dose,
				       d.Route, d.Frequency, d.Duration, d.DuartionUnit, d.RelationToFood, d.SpecialInstruction,
				       d.QtyPrescribed
				  FROM t_prescribeddrug d
				 WHERE d.BenVisitID IN (:ids) AND (d.Deleted IS NULL OR d.Deleted = 0)
				 ORDER BY d.PrescribedDrugID
				""", Map.of("ids", benVisitIDs), (rs, i) -> new VisitChild<>(rs.getLong("BenVisitID"),
				new PrescribedDrugDetails(text(rs, "GenericDrugName"), text(rs, "DrugTradeOrBrandName"),
						text(rs, "DrugForm"), text(rs, "DrugStrength"), text(rs, "Dose"), text(rs, "Route"),
						text(rs, "Frequency"), text(rs, "Duration"), text(rs, "DuartionUnit"),
						text(rs, "RelationToFood"), text(rs, "SpecialInstruction"), integer(rs, "QtyPrescribed"))));
	}

	public List<VisitChild<PrescriptionDetails>> findPrescriptions(Collection<Long> benVisitIDs) {
		return jdbc.query("""
				SELECT p.BenVisitID, p.DiagnosisProvided, p.Instruction, p.ConfirmatoryDiagnosis,
				       p.ExternalInvestigation, p.Remarks, p.ReferredToInstitute, p.Counsellingprovided
				  FROM t_prescription p
				 WHERE p.BenVisitID IN (:ids) AND (p.Deleted IS NULL OR p.Deleted = 0)
				 ORDER BY p.PrescriptionID
				""", Map.of("ids", benVisitIDs), (rs, i) -> new VisitChild<>(rs.getLong("BenVisitID"),
				new PrescriptionDetails(text(rs, "DiagnosisProvided"), text(rs, "Instruction"),
						text(rs, "ConfirmatoryDiagnosis"), text(rs, "ExternalInvestigation"), text(rs, "Remarks"),
						text(rs, "ReferredToInstitute"), text(rs, "Counsellingprovided"))));
	}

	/** Older free-text OPD rows (tb_stoptb_general_opd). */
	public List<OpdNoteDetails> findOpdNotes(Long benRegID, Long visitCode) {
		return jdbc.query("""
				SELECT o.id, o.created_date, o.vanID, o.visitCode, o.chief_complaint, o.medication, o.dosage,
				       o.frequency, o.duration, o.notes
				  FROM tb_stoptb_general_opd o
				 WHERE o.ben_reg_id = :benRegID AND o.visitCode = :visitCode AND (o.deleted IS NULL OR o.deleted = 0)
				 ORDER BY o.created_date DESC, o.id DESC
				""", Map.of("benRegID", benRegID, "visitCode", visitCode), (rs, i) -> new OpdNoteDetails(rs.getLong("id"),
				dateTime(rs, "created_date"), integer(rs, "vanID"), longValue(rs, "visitCode"),
				text(rs, "chief_complaint"), text(rs, "medication"), text(rs, "dosage"), text(rs, "frequency"),
				text(rs, "duration"), text(rs, "notes")));
	}

	/** All device orders of the beneficiary (any test type), by AMRIT ID. */
	public List<DeviceOrderRow> findDeviceOrders(Long beneficiaryID, Long visitCode) {
		return jdbc.query("""
				SELECT o.id, o.external_order_id, o.order_type, o.status, o.provider_code, o.vanID, o.visitCode,
				       o.created_date, o.error_message,
				       CASE o.order_type
				            WHEN 'XRAY_CHEST' THEN COALESCE(o.reason_to_close_xray, o.reason_to_close)
				            ELSE COALESCE(o.reason_to_close_mdrrif, o.reason_to_close_mtb, o.reason_to_close)
				       END AS reason_to_close
				  FROM tb_diagnostic_order o
				 WHERE o.beneficiary_id = :beneficiaryID AND o.visitCode = :visitCode
				   AND (o.deleted IS NULL OR o.deleted = 0)
				 ORDER BY o.created_date DESC, o.id DESC
				""", Map.of("beneficiaryID", beneficiaryID, "visitCode", visitCode), (rs, i) -> new DeviceOrderRow(rs.getLong("id"),
				text(rs, "external_order_id"), text(rs, "order_type"), text(rs, "status"), text(rs, "provider_code"),
				integer(rs, "vanID"), longValue(rs, "visitCode"), dateTime(rs, "created_date"),
				text(rs, "reason_to_close"), text(rs, "error_message")));
	}

	/** Results of the given orders, each with the X-ray or NAAT state the listing rules read from it. */
	public List<DeviceResultRow> findDeviceResults(Collection<String> externalOrderIDs) {
		return jdbc.query("""
				SELECT r.external_order_id, COALESCE(r.result_type, o.order_type) AS result_type, r.result_summary,
				       r.provider_status, r.tb_presence, r.tb_confidence, r.drug_resistance_presence, r.created_date
				  FROM tb_diagnostic_result r
				  LEFT JOIN tb_diagnostic_order o ON o.external_order_id = r.external_order_id
				 WHERE r.external_order_id IN (:ids) AND (r.deleted IS NULL OR r.deleted = 0)
				 ORDER BY r.created_date, r.id
				""", Map.of("ids", externalOrderIDs), (rs, i) -> {
			String type = text(rs, "result_type");
			String summary = text(rs, "result_summary");
			boolean xray = "XRAY_CHEST".equals(type);
			boolean naat = "MTB".equals(type) || "MTB_PLUS".equals(type);
			return new DeviceResultRow(text(rs, "external_order_id"), new DeviceResultDetails(type, summary,
					xray ? ResultValues.xray(summary).orElse(null) : null,
					naat ? ResultValues.naat(summary).orElse(null) : null, text(rs, "provider_status"),
					bool(rs, "tb_presence"), decimal(rs, "tb_confidence"), bool(rs, "drug_resistance_presence"),
					dateTime(rs, "created_date")));
		});
	}

	/**
	 * Documents of the beneficiary (X-ray image, CAD report, NAAT reports), by AMRIT ID, oldest first. A document
	 * is available once MMU-API has put it in S3 ({@code s3_path} set).
	 */
	public List<DocumentRow> findDocuments(Long beneficiaryID) {
		return jdbc.query("""
				SELECT d.id, d.external_order_id, d.diagnostic_order_id, d.order_type, d.document_type, d.asset_type,
				       d.content_type, d.original_file_name, d.created_date, d.s3_path
				  FROM tb_diagnostic_document d
				 WHERE d.beneficiary_id = :beneficiaryID AND (d.deleted IS NULL OR d.deleted = 0)
				 ORDER BY d.created_date, d.id
				""", Map.of("beneficiaryID", beneficiaryID), (rs, i) -> new DocumentRow(text(rs, "external_order_id"),
				longValue(rs, "diagnostic_order_id"), text(rs, "order_type"),
				new DocumentDetails(rs.getLong("id"), text(rs, "document_type"), text(rs, "asset_type"),
						text(rs, "content_type"), text(rs, "original_file_name"), dateTime(rs, "created_date"),
						text(rs, "s3_path") != null)));
	}

	/** One document by ID, if not deleted. */
	public Optional<StoredDocument> findDocument(Long documentID) {
		return jdbc.query("""
				SELECT d.id, d.beneficiary_id, d.document_type, d.content_type, d.original_file_name, d.s3_path
				  FROM tb_diagnostic_document d
				 WHERE d.id = :id AND (d.deleted IS NULL OR d.deleted = 0)
				""", Map.of("id", documentID), (rs, i) -> new StoredDocument(rs.getLong("id"),
				longValue(rs, "beneficiary_id"), text(rs, "document_type"), text(rs, "content_type"),
				text(rs, "original_file_name"), text(rs, "s3_path"))).stream().findFirst();
	}

	/** TB suspected records, by AMRIT ID or registration ID. */
	public List<TbSuspectedDetails> findTbSuspected(Long benRegID, Long beneficiaryID, Long visitCode) {
		return jdbc.query("""
				SELECT t.id, t.visit_date, t.visit_label, t.vanID, t.visitCode, t.reason_for_suspicion,
				       t.type_of_tb_case, t.is_referred, t.is_sputum_collected, t.sputum_submitted,
				       t.sputum_test_result, t.reason_for_refusal_sputum, t.is_chest_xray_done, t.chest_xray_result,
				       t.reason_for_refusal_xray, t.reason_for_refusal_mtb, t.mdr_rif_result, t.reason_for_refusal_mdrrif,
				       t.is_tb_confirmed, t.is_drtb_confirmed,
				       t.referral_facility, t.nikshay_id, t.followups
				  FROM tb_suspected t
				 WHERE (t.benRegID = :benRegID OR t.ben_id = :beneficiaryID) AND t.visitCode = :visitCode
				 ORDER BY COALESCE(t.visit_date, t.created_date) DESC, t.id DESC
				""", ids(benRegID, beneficiaryID).addValue("visitCode", visitCode),
				(rs, i) -> new TbSuspectedDetails(rs.getLong("id"),
				dateTime(rs, "visit_date"), text(rs, "visit_label"), integer(rs, "vanID"), longValue(rs, "visitCode"),
				text(rs, "reason_for_suspicion"), text(rs, "type_of_tb_case"), bool(rs, "is_referred"),
				bool(rs, "is_sputum_collected"), text(rs, "sputum_submitted"), text(rs, "sputum_test_result"),
				text(rs, "reason_for_refusal_sputum"), bool(rs, "is_chest_xray_done"), text(rs, "chest_xray_result"),
				text(rs, "reason_for_refusal_xray"), text(rs, "reason_for_refusal_mtb"), text(rs, "mdr_rif_result"),
				text(rs, "reason_for_refusal_mdrrif"), bool(rs, "is_tb_confirmed"), bool(rs, "is_drtb_confirmed"),
				text(rs, "referral_facility"), text(rs, "nikshay_id"), text(rs, "followups")));
	}

	/** TB treatment records of a confirmed case, by AMRIT ID or registration ID. */
	public List<TbConfirmedDetails> findTbConfirmed(Long benRegID, Long beneficiaryID, Long visitCode) {
		return jdbc.query("""
				SELECT c.id, c.regimen_type, c.treatment_start_date, c.expected_treatment_completion_date,
				       c.follow_up_date, c.monthly_follow_up_done, c.adherence_to_medicines, c.any_discomfort,
				       c.treatment_completed, c.actual_treatment_completion_date, c.treatment_outcome,
				       c.reason_for_not_completing, c.date_of_death, c.place_of_death, c.reason_for_death, c.remarks,
				       COALESCE(c.created_at, c.last_mod_date) AS recorded_on
				  FROM tb_confirmed_cases c
				 WHERE (c.benRegID = :benRegID OR c.ben_id = :beneficiaryID) AND c.visitCode = :visitCode
				 ORDER BY COALESCE(c.created_at, c.last_mod_date) DESC, c.id DESC
				""", ids(benRegID, beneficiaryID).addValue("visitCode", visitCode),
				(rs, i) -> new TbConfirmedDetails(rs.getLong("id"),
				text(rs, "regimen_type"), date(rs, "treatment_start_date"), date(rs, "expected_treatment_completion_date"),
				date(rs, "follow_up_date"), text(rs, "monthly_follow_up_done"), text(rs, "adherence_to_medicines"),
				bool(rs, "any_discomfort"), bool(rs, "treatment_completed"),
				date(rs, "actual_treatment_completion_date"), text(rs, "treatment_outcome"),
				text(rs, "reason_for_not_completing"), date(rs, "date_of_death"), text(rs, "place_of_death"),
				text(rs, "reason_for_death"), text(rs, "remarks"), dateTime(rs, "recorded_on")));
	}

	/** A null AMRIT ID never matches (-1 is not a real ID). */
	private static MapSqlParameterSource ids(Long benRegID, Long beneficiaryID) {
		return new MapSqlParameterSource("benRegID", benRegID).addValue("beneficiaryID",
				beneficiaryID == null ? -1L : beneficiaryID);
	}

	private static AddressDetails address(ResultSet rs, String prefix) throws SQLException {
		AddressDetails a = new AddressDetails(text(rs, prefix + "AddrLine1"), text(rs, prefix + "AddrLine2"),
				text(rs, prefix + "AddrLine3"), text(rs, prefix + "Village"), text(rs, prefix + "SubDistrict"),
				text(rs, prefix + "District"), text(rs, prefix + "State"), text(rs, prefix + "PinCode"));
		boolean empty = a.getAddressLine1() == null && a.getAddressLine2() == null && a.getAddressLine3() == null
				&& a.getVillage() == null && a.getSubDistrict() == null && a.getDistrict() == null && a.getState() == null
				&& a.getPinCode() == null;
		return empty ? null : a;
	}

	/** Text with surrounding spaces removed; null when empty. */
	private static String text(ResultSet rs, String column) throws SQLException {
		String value = rs.getString(column);
		return value == null || value.isBlank() ? null : value.trim();
	}

	private static Integer integer(ResultSet rs, String column) throws SQLException {
		Double value = decimal(rs, column);
		return value == null ? null : (int) Math.round(value);
	}

	private static Long longValue(ResultSet rs, String column) throws SQLException {
		long value = rs.getLong(column);
		return rs.wasNull() ? null : value;
	}

	/** Any number column, or a text column holding a number (e.g. t_phy_vitals.rbs); null when not a number. */
	private static Double decimal(ResultSet rs, String column) throws SQLException {
		Object value = rs.getObject(column);
		if (value instanceof Number number) {
			return number.doubleValue();
		}
		if (value instanceof String s && !s.isBlank()) {
			try {
				return Double.valueOf(s.trim());
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	private static Boolean bool(ResultSet rs, String column) throws SQLException {
		boolean value = rs.getBoolean(column);
		return rs.wasNull() ? null : value;
	}

	private static LocalDateTime dateTime(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toLocalDateTime();
	}

	private static LocalDate date(ResultSet rs, String column) throws SQLException {
		java.sql.Date value = rs.getDate(column);
		return value == null ? null : value.toLocalDate();
	}
}
