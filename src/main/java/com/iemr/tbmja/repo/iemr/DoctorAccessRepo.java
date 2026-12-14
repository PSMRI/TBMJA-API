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

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.iemr.tbmja.data.iemr.User;

/**
 * Reads what Admin-API writes for a Clinical Specialist doctor: the account (m_user), the role row and the
 * linked camps. Always read from the database, never from the Redis user cache, so a deactivation or a camp
 * change applies on the next request.
 */
@org.springframework.stereotype.Repository
public interface DoctorAccessRepo extends Repository<User, Integer> {

	/**
	 * One row of {@link #findAccess}: whether the user is an active doctor, their active role rows, and one linked
	 * camp (van ID and name), or no camp (null van ID) when they have none.
	 */
	interface Access {
		/** 1 if the user is an active Clinical Specialist doctor, else 0. */
		Number getActiveDoctor();

		/** Active "Clinical Specialist" role rows of the user. */
		Number getSpecialistRoles();

		Integer getVanID();

		String getVanName();
	}

	/**
	 * The access check and the linked camps in one query: one row per camp currently linked to the doctor, by
	 * name, each carrying the two checks; a single row with a null van ID when no camp is linked. Active doctor:
	 * the same StatusID rule as Common-API login.
	 */
	@Query(value = """
			SELECT a.active_doctor AS activeDoctor, a.specialist_roles AS specialistRoles,
			       c.VanID AS vanID, v.VanName AS vanName
			  FROM (SELECT (SELECT COUNT(*) FROM m_user
			                 WHERE UserID = :userID AND COALESCE(Deleted, false) = false
			                   AND StatusID <= 2 AND IsClinicianSpecialist = true) AS active_doctor,
			               (SELECT COUNT(*) FROM m_userservicerolemapping m JOIN m_role r ON r.RoleID = m.RoleID
			                 WHERE m.UserID = :userID AND COALESCE(m.Deleted, false) = false
			                   AND COALESCE(r.Deleted, false) = false
			                   AND r.RoleName = 'Clinical Specialist') AS specialist_roles) a
			  LEFT JOIN (m_clinical_specialist_camp_mapping c
			             JOIN m_van v ON v.VanID = c.VanID AND COALESCE(v.Deleted, false) = false)
			         ON c.UserID = :userID AND c.Deleted = false
			 ORDER BY v.VanName, c.VanID
			""", nativeQuery = true)
	List<Access> findAccess(@Param("userID") Integer userID);

	/** The user's login name, for CreatedBy / ModifiedBy. */
	@Query(value = "SELECT UserName FROM m_user WHERE UserID = :userID", nativeQuery = true)
	String findUserName(@Param("userID") Integer userID);

	/** Name and specialist type of a doctor, copied onto an assessment. */
	interface Doctor {
		String getUserName();

		String getFullName();

		String getSpecialistType();
	}

	@Query(value = "SELECT UserName AS userName, TRIM(CONCAT_WS(' ', FirstName, MiddleName, LastName)) AS fullName,"
			+ " SpecialistType AS specialistType FROM m_user WHERE UserID = :userID", nativeQuery = true)
	Doctor findDoctor(@Param("userID") Integer userID);
}
