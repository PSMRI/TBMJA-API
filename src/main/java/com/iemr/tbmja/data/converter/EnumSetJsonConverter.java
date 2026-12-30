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

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.AttributeConverter;

/**
 * Saves a set of enum codes as a JSON array, for example ["RIGHT_UPPER_ZONE","OTHER_SITES"]. The codes are always
 * written in the enum's order. No choice is saved as NULL.
 */
public abstract class EnumSetJsonConverter<E extends Enum<E>> implements AttributeConverter<Set<E>, String> {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final JavaType listType;

	protected EnumSetJsonConverter(Class<E> enumClass) {
		this.listType = MAPPER.getTypeFactory().constructCollectionType(List.class, enumClass);
	}

	@Override
	public String convertToDatabaseColumn(Set<E> codes) {
		if (codes == null || codes.isEmpty()) {
			return null;
		}
		Set<E> inEnumOrder = EnumSet.copyOf(codes);
		try {
			return MAPPER.writeValueAsString(inEnumOrder);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("Could not save the codes " + codes, e);
		}
	}

	@Override
	public Set<E> convertToEntityAttribute(String json) {
		if (json == null || json.isBlank()) {
			return null;
		}
		try {
			List<E> codes = MAPPER.readValue(json, listType);
			if (codes.isEmpty()) {
				return null;
			}
			return EnumSet.copyOf(codes);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("Could not read the codes " + json, e);
		}
	}
}
