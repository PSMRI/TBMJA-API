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
package com.iemr.tbmja.data.converter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.OutcomeSubCondition;

class EnumSetJsonConverterTest {

	private final OutcomeSubConditionsConverter converter = new OutcomeSubConditionsConverter();

	@Test
	void savesCodesAsAJsonArrayInTheEnumsOrder() {
		Set<OutcomeSubCondition> chosen = Set.of(OutcomeSubCondition.EPTB_OTHER, OutcomeSubCondition.EPTB_PLEURAL);

		String json = converter.convertToDatabaseColumn(chosen);

		assertEquals("[\"EPTB_PLEURAL\",\"EPTB_OTHER\"]", json);
		assertEquals(chosen, converter.convertToEntityAttribute(json));
	}

	@Test
	void noChoiceIsSavedAsNull() {
		assertNull(converter.convertToDatabaseColumn(null));
		assertNull(converter.convertToDatabaseColumn(Set.of()));
		assertNull(converter.convertToEntityAttribute(null));
		assertNull(converter.convertToEntityAttribute("[]"));
	}
}
