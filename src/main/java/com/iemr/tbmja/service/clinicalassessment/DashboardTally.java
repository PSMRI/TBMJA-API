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

import com.iemr.tbmja.data.enums.AgeGroup;
import com.iemr.tbmja.data.enums.SexGroup;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.Breakdown;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.Count;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.Indicator;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardPerson;

/**
 * Counts people for one dashboard indicator: the total and each sex, age and pregnancy group. Turned into an
 * {@link Indicator} at the end, with percents out of another tally (the indicator's base) when there is one.
 */
class DashboardTally {


	private long total;
	private long male;
	private long female;
	private long transgender;
	private long sexUnknown;
	private long underThree;
	private long children;
	private long adults;
	private long elderly;
	private long ageUnknown;
	private long pregnant;

	void add(DashboardPerson person) {
		total++;

		switch (person.getSex()) {
			case MALE -> male++;
			case FEMALE -> female++;
			case TRANSGENDER -> transgender++;
			default -> sexUnknown++;
		}

		switch (person.getAge()) {
			case UNDER_THREE -> underThree++;
			case CHILD -> children++;
			case ADULT -> adults++;
			case ELDERLY -> elderly++;
			default -> ageUnknown++;
		}

		if (person.isPregnant()) {
			pregnant++;
		}
	}

	long total() {
		return total;
	}

	/**
	 * @param base          the tally percents are taken out of (each group out of the same group of the base);
	 *                      null for an indicator without percents
	 * @param withPregnancy include the pregnancy count (PRD: only for some indicators)
	 */
	Indicator toIndicator(DashboardTally base, boolean withPregnancy) {
		Count pregnantCount = null;
		if (withPregnancy) {
			pregnantCount = count(pregnant, base == null ? null : base.pregnant);
		}
		Breakdown breakdown = new Breakdown(
				count(male, base == null ? null : base.male),
				count(female, base == null ? null : base.female),
				count(transgender, base == null ? null : base.transgender),
				count(sexUnknown, base == null ? null : base.sexUnknown),
				count(underThree, base == null ? null : base.underThree),
				count(children, base == null ? null : base.children),
				count(adults, base == null ? null : base.adults),
				count(elderly, base == null ? null : base.elderly),
				count(ageUnknown, base == null ? null : base.ageUnknown),
				pregnantCount);
		return new Indicator(count(total, base == null ? null : base.total), breakdown);
	}

	/** n, and n out of {@code base} as a percent with one decimal (null without a base or when it is 0). */
	static Count count(long n, Long base) {
		if (base == null || base == 0) {
			return new Count(n, null);
		}
		double percent = Math.round(n * 1000.0 / base) / 10.0;
		return new Count(n, percent);
	}
}
