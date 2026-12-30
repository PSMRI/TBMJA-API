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
package com.iemr.tbmja.data.enums;

/**
 * "Location of Abnormality" on the assessment form. Several may be chosen. OTHER_SITES needs the "Other sites" text
 * on submit.
 */
public enum AbnormalityLocation {
	RIGHT_UPPER_ZONE, RIGHT_MIDDLE_ZONE, RIGHT_LOWER_ZONE,
	LEFT_UPPER_ZONE, LEFT_MIDDLE_ZONE, LEFT_LOWER_ZONE,
	BILATERAL_LUNG, DIFFUSE_LUNG,
	RIGHT_PLEURA, LEFT_PLEURA, BILATERAL_PLEURA,
	RIGHT_HILUM, LEFT_HILUM, BILATERAL_HILA,
	MEDIASTINUM, HEART, PERICARDIAL_REGION, BONES_RIBS_CHEST_WALL,
	OTHER_SITES
}
