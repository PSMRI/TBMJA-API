package com.iemr.tbmja.testsupport;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;

import com.iemr.tbmja.dto.Filters;

/** Filter shapes the dashboard sends: none, dated, each area level, role scope, denied, camp windows. */
public final class DashboardFixtures {

    private DashboardFixtures() { }

    public static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-09-01";
        f.to = "2026-11-30";
        return f;
    }

    public static Filters at(String level) {
        Filters f = dated();
        switch (level) {
            case "team" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; f.village = "4021"; f.team = "12"; }
            case "village" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; f.village = "4021"; }
            case "facility" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; f.facility = "88"; }
            case "tu" -> { f.state = "5"; f.district = "151"; f.tu = "1352"; }
            case "district" -> { f.state = "5"; f.district = "151"; }
            case "state" -> f.state = "5";
            default -> { }
        }
        return f;
    }

    public static Stream<Arguments> places() {
        List<Arguments> out = new ArrayList<>();
        for (String l : List.of("", "state", "district", "tu", "facility", "village", "team")) out.add(Arguments.of(l.isEmpty() ? "all" : l, at(l)));
        Filters scoped = dated();
        scoped.scopeStates = List.of(5);
        scoped.scopeTeams = List.of(12, 13);
        out.add(Arguments.of("scoped", scoped));
        Filters denied = dated();
        denied.denyGeo = true;
        out.add(Arguments.of("denied", denied));
        Filters camps = dated();
        camps.campStatus = "ongoing";
        camps.campWindows = new ArrayList<>(List.of(new Filters.CampWindow(12, 4021, "2026-10-01", "2026-10-03")));
        out.add(Arguments.of("camps", camps));
        Filters undated = new Filters();
        out.add(Arguments.of("undated", undated));
        return out.stream();
    }

}
