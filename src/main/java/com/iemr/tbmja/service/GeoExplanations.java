package com.iemr.tbmja.service;

import com.iemr.tbmja.web.Explanation;
import com.iemr.tbmja.web.Explanation.Metric;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.iemr.tbmja.web.Explanation.DATES_DEFAULT;
import static com.iemr.tbmja.web.Explanation.metric;

/**
 * The {@code explanation} text of GET /api/camps and GET /api/dashboard/geo (the UI's info button). The wording
 * follows the rules of {@link CampService} and {@link CoverageService}: change it with them.
 */
public final class GeoExplanations {

    /** The day the ongoing / conducted status is compared with (CampService.statusDay). */
    static final String LAST_DATA_DAY = "the last day in the data (the day before the last nightly refresh, or today when the live tables are read)";

    private GeoExplanations() {
    }

    private static final String CAMP_RECORDS = "Camp team visits recorded in villages of the selected area; a camp is all visits "
            + "of one camp team in one village.";
    private static final String CAMP_DATE = "Visit days inside the selected date range." + DATES_DEFAULT;
    private static final String AREA = "Selected state, district, block/TU, PHI, village and camp team.";
    private static final String CAMP_MISSING = "Visits in villages that are not in the location masters are not counted.";

    /** GET /api/camps */
    public static Map<String, Object> camps() {
        String allCamps = " Counts every camp in the period, even when the list is limited by camp status.";
        List<Metric> m = new ArrayList<>();
        m.add(metric("summary.total", "Camps").count()
                .meaning("Number of camps in the selected area and dates." + allCamps)
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("summary.conducted", "Conducted camps").count()
                .meaning("Camps whose last visit day is before " + LAST_DATA_DAY + ".")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("summary.ongoing", "Ongoing camps").count()
                .meaning("Camps whose last visit day is on or after " + LAST_DATA_DAY + ": the team was in the field "
                        + "on the latest day the data holds. Today's visits are only in the data after the next refresh.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("summary.notConducted", "Camps not conducted")
                .meaning("Planned camps that did not happen.")
                .missingValues("Always null: AMRIT has no camp plans (microplanning), so a camp that did not happen is not recorded."));
        m.add(metric("summary.planned", "Planned camps")
                .meaning("Camps planned for the period.")
                .missingValues("Always null: AMRIT has no camp plans (microplanning)."));
        m.add(metric("summary.mopUp", "Villages needing mop-up").count()
                .meaning("Finished camp villages (a camp in the period and no ongoing camp) where fewer than "
                        + "mopUpThreshold percent of the people registered in the village were screened for TB. "
                        + "Equals the number of rows in mopUpVillages.")
                .formula("Count of finished camp villages where People screened ÷ People registered × 100 is below mopUpThreshold")
                .recordsCounted("Villages with at least one camp in the selected area and dates and no ongoing camp." + allCamps)
                .dateRule(CAMP_DATE).filterRules(AREA)
                .missingValues("Villages with nobody registered are not counted."));
        m.add(metric("mopUpVillages", "Villages needing mop-up (list)")
                .meaning("The villages counted in summary.mopUp, lowest coverage first: villageId, villageName, enumerated "
                        + "(people registered in the village), screened (people screened in the selected dates) and coverage.")
                .formula("coverage = screened ÷ enumerated × 100, below mopUpThreshold")
                .recordsCounted("Villages with at least one camp in the selected area and dates and no ongoing camp." + allCamps)
                .dateRule(CAMP_DATE).filterRules(AREA)
                .missingValues("Villages with nobody registered are left out. Null when the programme has no coverage."));
        m.add(metric("summary.mopUpThreshold", "Mop-up threshold")
                .meaning("The coverage percent below which a camp village needs a mop-up camp. Set by the server (default 85)."));
        m.add(metric("summary.villages", "Villages with camps").count()
                .meaning("Number of different villages that had at least one camp.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("summary.teams", "Camp teams").count()
                .meaning("Number of different camp teams that ran at least one camp.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("sync.staleTeams", "Block teams not synced").count()
                .meaning("Camp teams with at least one STALE camp, judged only on the team's last recorded sync time "
                        + "(teamLastSyncAt), not on whether the camp's data is on the central server: an ongoing camp whose "
                        + "team's last recorded sync is more than staleHours whole hours ago (the time since is cut to whole "
                        + "hours, so with staleHours = 24 a sync 24 hours 30 minutes ago is still OK; stale from 25 whole hours), "
                        + "or a finished camp whose team's last recorded sync is before the camp's last day. A team can be "
                        + "counted even when all its camp data has arrived.")
                .recordsCounted(CAMP_RECORDS)
                .dateRule(CAMP_DATE + " The last recorded sync time comes from the nightly reporting copy, so it can lag: "
                        + "a team that synced after the last data refresh still shows its older sync time, and can be "
                        + "counted here, until the next refresh.")
                .filterRules(AREA)
                .missingValues("Teams that never synced are counted in teamsNeverSynced, not here."));
        m.add(metric("sync.staleTeamIds", "Ids of block teams not synced")
                .meaning("The camp team (van) ids counted in staleTeams."));
        m.add(metric("summary.people", "People seen").count()
                .formula("Sum of People seen over all camps")
                .meaning("People seen at the camps, added up over the camps; a person seen at two camps counts twice.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("camps.days", "Camp days").count()
                .meaning("Number of different days on which the camp team visited the village.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("camps.people", "People seen at the camp").count()
                .meaning("Unique people the camp team saw in the village during the camp.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA).missingValues(CAMP_MISSING));
        m.add(metric("camps.status", "Camp status")
                .meaning("Ongoing if the camp's last visit day is on or after " + LAST_DATA_DAY + ", otherwise Conducted.")
                .recordsCounted(CAMP_RECORDS).dateRule(CAMP_DATE).filterRules(AREA));
        return Explanation.of(
                "Camps in the selected area and dates: each camp is one camp team's visits to one village, with its days, "
                        + "people seen and status.",
                null, null, m);
    }

    /** GET /api/dashboard/geo: each summary level (states ... campTeams) has total, active and inactive. */
    public static Map<String, Object> geo() {
        String[][] levels = {{"states", "States"}, {"districts", "Districts"}, {"blocks", "Blocks / TUs"},
                {"phis", "PHIs"}, {"villages", "Villages"}, {"campTeams", "Camp teams"}};
        String date = "A location is active when a camp in it has visit days inside the selected date range." + DATES_DEFAULT;
        List<Metric> m = new ArrayList<>();
        for (String[] lv : levels) {
            boolean teams = lv[0].equals("campTeams");
            String records = teams
                    ? "Camp teams with any visit in the selected area, at any date, plus a team lead's own teams."
                    : lv[1] + " of the programme's geography inside the selected area.";
            String filters = AREA + " Levels at or above the deepest selected level are not listed.";
            m.add(metric(lv[0] + ".total", lv[1] + ": total").count()
                    .meaning(teams ? "All camp teams working in the selected area." : "All " + lv[1].toLowerCase() + " in the selected area.")
                    .recordsCounted(records).dateRule(teams ? "Any date." : "Any date: the total does not depend on the dates.")
                    .filterRules(filters).missingValues(teams ? null : "Deleted locations are not counted."));
            m.add(metric(lv[0] + ".active", lv[1] + ": active").count()
                    .meaning(teams ? "Camp teams that ran at least one camp in the selected dates."
                            : lv[1] + " with at least one camp (conducted or ongoing) in the selected dates.")
                    .recordsCounted(records).dateRule(date).filterRules(filters)
                    .missingValues("Active is never more than the total."));
            m.add(metric(lv[0] + ".inactive", lv[1] + ": inactive").count()
                    .formula("Total − Active")
                    .meaning(teams ? "Camp teams with no camp in the selected dates." : lv[1] + " with no camp in the selected dates.")
                    .recordsCounted(records).dateRule(date).filterRules(filters));
        }
        return Explanation.of(
                "How many states, districts, blocks, PHIs, villages and camp teams are in the selected area, and how many "
                        + "of them were active (had a camp) in the selected dates.",
                "Inactive = Total − Active",
                null, m);
    }
}
