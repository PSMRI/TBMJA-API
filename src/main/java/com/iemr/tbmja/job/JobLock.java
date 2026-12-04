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
package com.iemr.tbmja.job;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs a task on at most one TBMJA-API instance at a time, using a MySQL named lock. The lock belongs to a
 * connection, so one connection is held for the whole run and the task uses others from the pool.
 */
@Component
public class JobLock {

	private static final Logger logger = LoggerFactory.getLogger(JobLock.class);

	private final DataSource dataSource;

	public JobLock(DataSource dataSource) {
		this.dataSource = dataSource;
	}

	/** Runs {@code task} if the lock is free; returns false without running it when another instance holds it. */
	public boolean runExclusively(String lockName, Runnable task) {
		try (Connection connection = dataSource.getConnection()) {
			if (!call(connection, "SELECT GET_LOCK(?, 0)", lockName)) {
				return false;
			}
			try {
				task.run();
			} finally {
				call(connection, "SELECT RELEASE_LOCK(?)", lockName);
			}
			return true;
		} catch (SQLException e) {
			logger.error("Job lock {} could not be taken or released", lockName, e);
			return false;
		}
	}

	private static boolean call(Connection connection, String sql, String lockName) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, lockName);
			try (ResultSet rs = statement.executeQuery()) {
				return rs.next() && rs.getInt(1) == 1;
			}
		}
	}
}
