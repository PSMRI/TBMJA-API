package com.iemr.tbmja.disease.tb;

import com.iemr.tbmja.web.Explanation;
import com.iemr.tbmja.web.Explanation.Metric;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.iemr.tbmja.web.Explanation.DATES_DEFAULT;
import static com.iemr.tbmja.web.Explanation.GEO_FILTERS;
import static com.iemr.tbmja.web.Explanation.metric;

/**
 * The {@code explanation} text of the TB dashboard responses (the UI's info button). Each metric id is the key
 * or code the response already uses for that value. The wording follows the counting rules of
 * {@link TbScreeningService}, {@link TbIndicatorService} and {@link TbVillageSummaryService}: change it with them.
 */
final class TbExplanations {

    private TbExplanations() {
    }

    private static final String SOURCE = "Logic and Formulas (TB cascade indicators)";

    // ------------------------------------------------------------------ shared rules

    private static final String SCREEN_DATE = "Screening visit date inside the selected date range." + DATES_DEFAULT;
    private static final String SCREEN_DATE_RESULTS = "People are picked by screening visit date inside the selected date range; "
            + "their test and treatment results are counted whatever their date." + DATES_DEFAULT;
    private static final String REG_DATE = "Registration date inside the selected date range." + DATES_DEFAULT;
    private static final String SCREENED_PEOPLE = "Unique people with a TB screening visit in the selected area and dates, each counted once.";
    private static final String MISSING_ADDRESS = "People whose permanent address village is not in the selected area are not counted.";
    private static final String MISSING_RESULT = MISSING_ADDRESS + " A blank test result counts as not done.";

    // ------------------------------------------------------------------ outcomes (care cascade)

    /** GET /api/dashboard/outcomes: one entry per cascade key. */
    static Map<String, Object> outcomes() {
        List<Metric> m = new ArrayList<>();
        m.add(stage("screened", "Screened for TB (1.0)",
                "People who answered the TB symptom screening (with or without symptoms).", null, null));
        m.add(stage("cxr", "Chest X-ray done (1.1)",
                "Screened people who have a chest X-ray result.", "cxr", "screened"));
        m.add(stage("presumptive", "Presumptive TB (1.2)",
                "Screened people who reported TB symptoms or whose chest X-ray is suggestive of TB.", "presumptive", "screened"));
        m.add(stage("abnormalXray", "Presumptive on X-ray only (1.3)",
                "People with no symptoms whose chest X-ray is suggestive of TB.", "abnormalXray", "presumptive"));
        m.add(stage("sputum", "Diagnostic test done (1.4)",
                "Presumptive people who have a sputum test result.", "sputum", "presumptive"));
        m.add(stage("truenat", "Rapid molecular test (1.5)",
                "Tested people who received a rapid molecular (Truenat) test; currently the same people as 1.4.", "truenat", "sputum"));
        m.add(stage("tbDetected", "TB detected (2.0)",
                "People whose sputum test result is TB Positive.", "tbDetected", "truenat"));
        m.add(stage("tbDx", "TB detected (2.0)",
                "Same value as tbDetected, kept for older charts.", "tbDx", "truenat"));
        m.add(stage("asymptomaticTb", "Asymptomatic TB (2.1)",
                "TB Positive people who were presumptive on chest X-ray only, without symptoms.", "asymptomaticTb", "abnormalXray"));
        m.add(stage("conf", "Bacteriologically confirmed (2.2)",
                "People with bacteriologically confirmed pulmonary TB (sputum test TB Positive).", "conf", "truenat"));
        m.add(stage("treated", "Started on treatment (3.0)",
                "Bacteriologically confirmed people with a treatment start date.", "treated", "conf"));
        m.add(stage("newRelapseTreated", "New and relapse on treatment (3.4)",
                "People started on treatment who reported a past TB history in screening.", "newRelapseTreated", "treated"));
        m.add(stage("rif", "Rifampicin resistance tested (4.0)",
                "Confirmed TB people who have a Rifampicin resistance test result.", "rif", "conf"));
        m.add(stage("drtb", "RR/MDR-TB diagnosed (4.1)",
                "People confirmed with drug-resistant (RR/MDR) TB.", "drtb", "rif"));
        m.add(stage("drtbTreated", "RR/MDR-TB on treatment (5.0)",
                "Drug-resistant TB people with a treatment start date.", "drtbTreated", "drtb"));
        m.add(base("cxrEligible", "Eligible for chest X-ray",
                "Base for chest X-ray completion: every screened person, so it equals screened."));
        m.add(base("tnEligible", "Eligible for Truenat",
                "Base for Truenat testing: every presumptive person, so it equals presumptive."));
        m.add(base("households", "Households enumerated",
                "Unique households whose first registered member was registered in the selected area and dates (the same value as the households total).")
                .recordsCounted("Unique household ids of registered people, each counted once.")
                .dateRule(REG_DATE));
        m.add(base("sputumCollected", "Sputum collected",
                "Screened people who had a sputum sample collected (any of their suspected-TB records marked sputum collected)."));
        String prev = "Compared with the same number of days just before the selected dates (for example 1 to 30 Nov "
                + "against 2 to 31 Oct). With no dates selected, the last 30 days against the 30 days before.";
        for (String k : TbScreeningService.CHANGE_KEYS) {
            m.add(metric("change." + k, "Change in " + LABELS.get(k).toLowerCase())
                    .meaning("How much " + LABELS.get(k).toLowerCase() + " went up or down against the previous period. "
                            + "A negative value is a fall.")
                    .recordsCounted(SCREENED_PEOPLE)
                    .formula("(This period − Previous period) ÷ Previous period × 100")
                    .numerator("This period − Previous period")
                    .denominator("Previous period")
                    .dateRule(prev)
                    .filterRules(GEO_FILTERS + " The previous period uses the same area, team and camp status filters.")
                    .rounding(Explanation.ROUND_PCT)
                    .missingValues("Null for all values when all dates are selected (there is no previous period).")
                    .zeroDenominator(Explanation.ZERO_DEN));
        }
        m.add(base("tbFound.bacteriologicallyConfirmed", "Bacteriologically confirmed",
                "People with bacteriologically confirmed pulmonary TB (2.2); the same value as conf."));
        m.add(base("tbFound.rifampicinResistant", "Rifampicin resistant",
                "People confirmed with RR/MDR-TB (4.1); the same value as drtb."));
        m.add(metric("tbFound.clinicallyDiagnosed", "Clinically diagnosed")
                .meaning("People with clinically diagnosed (bacteriologically negative) TB, indicator 3.1.")
                .missingValues("Always null: the indicator sheet has no rule for 3.1 yet."));
        return Explanation.of(
                "Counts unique people screened for TB in the selected area and dates, and how many of them reached each "
                        + "step of the TB care cascade: chest X-ray, presumptive TB, testing, diagnosis, treatment and drug-resistance testing.",
                "Stage % = Stage count ÷ Previous stage count × 100",
                SOURCE, m);
    }

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("screened", "People screened"), Map.entry("cxr", "People with a chest X-ray result"),
            Map.entry("presumptive", "People with presumptive TB"), Map.entry("abnormalXray", "People presumptive on X-ray only"),
            Map.entry("sputum", "People with a diagnostic test result"), Map.entry("truenat", "People with a rapid molecular test"),
            Map.entry("tbDetected", "People detected with TB"), Map.entry("tbDx", "People detected with TB"),
            Map.entry("asymptomaticTb", "People with asymptomatic TB"), Map.entry("conf", "People with bacteriologically confirmed TB"),
            Map.entry("treated", "Confirmed people started on treatment"), Map.entry("newRelapseTreated", "New and relapse people on treatment"),
            Map.entry("rif", "People tested for Rifampicin resistance"), Map.entry("drtb", "People with RR/MDR-TB"),
            Map.entry("drtbTreated", "RR/MDR-TB people on treatment"),
            Map.entry("households", "Households enumerated"));

    /** A cascade stage: a count, with its % against the previous stage (none for the first). */
    private static Metric stage(String id, String label, String meaning, String part, String whole) {
        Metric x = metric(id, label).meaning(meaning)
                .recordsCounted(SCREENED_PEOPLE)
                .dateRule(SCREEN_DATE_RESULTS)
                .filterRules(GEO_FILTERS)
                .eligibility("People with a TB screening visit in the period.")
                .missingValues(MISSING_RESULT);
        if (whole == null) return x.count().formula("Count of unique people; the first stage of the cascade.");
        return x.percent(LABELS.get(part) + " ÷ " + LABELS.get(whole) + " × 100", LABELS.get(part), LABELS.get(whole))
                .rounding("The value is a whole-number count; the stage % is rounded to 1 decimal place.");
    }

    private static Metric base(String id, String label, String meaning) {
        return metric(id, label).meaning(meaning).count()
                .recordsCounted(SCREENED_PEOPLE)
                .dateRule(SCREEN_DATE)
                .filterRules(GEO_FILTERS)
                .missingValues(MISSING_ADDRESS);
    }

    // ------------------------------------------------------------------ indicators

    /** GET /api/dashboard/indicators: one entry per indicator code. */
    static Map<String, Object> indicators() {
        String[][] meanings = {
                {"1.0", "People who answered the TB symptom screening, with or without symptoms."},
                {"1.1", "Screened people who have a chest X-ray result."},
                {"1.2", "Screened people who reported TB symptoms or whose chest X-ray is suggestive of TB."},
                {"1.3", "People with no symptoms whose chest X-ray is suggestive of TB."},
                {"1.4", "Presumptive people who have a sputum test result."},
                {"1.5", "People tested (1.4) who received a rapid molecular (Truenat) test; currently the same people as 1.4."},
                {"2.0", "People whose sputum test result is TB Positive."},
                {"2.1", "TB Positive people who were presumptive on chest X-ray only, without symptoms."},
                {"2.2", "People with bacteriologically confirmed pulmonary TB (sputum test TB Positive)."},
                {"3.0", "Bacteriologically confirmed people with a treatment start date."},
                {"3.1", "Not calculated yet: no rule is defined for it, so the value is null."},
                {"3.2", "Not calculated yet: no rule is defined for it, so the value is null."},
                {"3.3", "All forms of TB started on treatment (3.0 + 3.1 + 3.2); currently equals 3.0 because 3.1 and 3.2 are not calculated."},
                {"3.4", "People started on treatment who reported a past TB history in screening."},
                {"4.0", "Confirmed TB people (2.2) who have a Rifampicin resistance test result."},
                {"4.1", "People confirmed with drug-resistant (RR/MDR) TB."},
                {"5.0", "Drug-resistant TB people with a treatment start date."}};
        List<Metric> m = new ArrayList<>();
        for (String[] row : meanings) {
            String code = row[0];
            TbIndicatorService.Indicator ind = TbIndicatorService.INDICATORS.stream()
                    .filter(i -> i.code().equals(code)).findFirst().orElseThrow();
            Metric x = metric(code, ind.name()).meaning(row[1]).count()
                    .recordsCounted(SCREENED_PEOPLE)
                    .dateRule(SCREEN_DATE_RESULTS)
                    .filterRules(GEO_FILTERS)
                    .eligibility("People with a TB screening visit in the period.")
                    .missingValues(MISSING_RESULT);
            if (code.equals("3.3")) x.formula("3.0 + 3.1 + 3.2");
            if (code.equals("3.1") || code.equals("3.2")) {
                x.rounding(null).missingValues("No rule is defined, so the value is null and marked not available.");
            }
            m.add(x);
        }
        m.add(metric("people", "People with a screening visit").count()
                .meaning("All people with a TB screening visit in the selected area and dates, whatever the screening answer.")
                .recordsCounted(SCREENED_PEOPLE)
                .dateRule(SCREEN_DATE)
                .filterRules(GEO_FILTERS)
                .missingValues(MISSING_ADDRESS));
        m.add(metric("monthly", "Indicator by month").count()
                .meaning("The indicator's people split by month (year-month). Each person is counted once, in the month "
                        + "of their first screening visit in the selected dates, so the months add up to the indicator's value.")
                .recordsCounted(SCREENED_PEOPLE)
                .dateRule("Month of the person's first TB screening visit in the selected dates. Every month in the range "
                        + "is listed, with 0 when nobody was counted." + DATES_DEFAULT)
                .filterRules(GEO_FILTERS)
                .eligibility("Same people as the indicator.")
                .missingValues("People with no screening date are listed under the month key unknown. "
                        + "Null for 3.1 and 3.2, which have no rule yet."));
        m.add(metric("breakdown", "Indicator by sex, age and setting").count()
                .meaning("Sub-rows of the indicator, each with its own value and monthly split. Group sex: Male (.1), "
                        + "Female (.2), Transgender (.6), Sex not recorded (.7). Group age: 15 years or less (.3), over "
                        + "15 years (.4), Age not recorded (.8). Group setting: At community level (.5).")
                .recordsCounted(SCREENED_PEOPLE)
                .formula("Sex rows add up to the indicator's value; age rows add up to the indicator's value. "
                        + "At community level equals the value, because every screening is done at a community camp.")
                .dateRule("Age is worked out on the person's registration date."
                        + DATES_DEFAULT)
                .filterRules(GEO_FILTERS)
                .eligibility("Same people as the indicator. 3.3 repeats the rows of 3.0.")
                .missingValues("People with no sex recorded are in Sex not recorded; people with no date of birth are "
                        + "in Age not recorded. Null for 3.1 and 3.2, which have no rule yet."));
        m.add(metric("target", "FCSDS target for the quarter")
                .meaning("The full-quarter FCSDS target of the indicator.")
                .missingValues("Always null: no FCSDS targets are recorded yet."));
        m.add(metric("expectedToday", "Expected by today")
                .meaning("The share of the quarter target expected by today.")
                .formula("Target × Days elapsed ÷ Days in quarter")
                .missingValues("Always null while the target is null."));
        m.add(metric("quarter", "Quarter")
                .meaning("The calendar quarter (Jan to Mar, Apr to Jun, Jul to Sep, Oct to Dec) that holds the selected end "
                        + "date, or today: its first and last day, its number of days, and how many of them have passed up to "
                        + "today (first day and today both counted; all of them for a past quarter, 0 for a future one)."));
        return Explanation.of(
                "FCSDS TB cascade indicators for the selected area and dates: how many unique people reached each step from "
                        + "screening to diagnosis, treatment and drug-resistant TB care.",
                "Each indicator is a count of unique people; a person is counted once even with several visits or tests.",
                SOURCE, m);
    }

    // ------------------------------------------------------------------ breakdown

    /** GET /api/dashboard/breakdown: one row per area. */
    static Map<String, Object> breakdown() {
        String people = "People registered in the area, by permanent address village.";
        String areas = GEO_FILTERS + " Rows are the areas one level below the selected area (all states shows states, "
                + "a state shows its districts, and so on), or the level asked for.";
        String missing = "People whose address village is not in the location masters are left out.";
        List<Metric> m = new ArrayList<>();
        m.add(metric("rows.screened", "Screened").count()
                .meaning("People in the area screened for TB (1.0) in the selected dates.")
                .recordsCounted(people).dateRule(SCREEN_DATE).filterRules(areas).missingValues(missing));
        m.add(metric("rows.enumerated", "Enumerated").count()
                .meaning("All people registered in the area, whatever the dates.")
                .recordsCounted(people).filterRules(areas).missingValues(missing));
        m.add(metric("rows.coverage", "Coverage").percent("Screened ÷ Enumerated × 100", "Screened", "Enumerated")
                .meaning("Share of the registered people in the area who were screened.")
                .recordsCounted(people).dateRule(SCREEN_DATE).filterRules(areas).missingValues(missing));
        m.add(metric("rows.presumptive", "Presumptive TB").count()
                .meaning("Screened people with TB symptoms or a chest X-ray suggestive of TB (1.2).")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.detected", "TB detected").count()
                .meaning("Screened people whose sputum test is TB Positive (2.0).")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.treated", "Started on treatment").count()
                .meaning("Confirmed TB people with a treatment start date (3.0).")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.cxrDone", "CXR done").count()
                .meaning("Screened people with a chest X-ray result (1.1).")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.abnormalCxr", "Abnormal CXR").count()
                .meaning("Screened people with an abnormal chest X-ray: suggestive of TB (TB Presumptive / Positive) or "
                        + "abnormal but not suggestive of TB. Normal and invalid results are not counted.")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.sputum", "Sputum").count()
                .meaning("Screened people whose sputum sample was collected, as the Sputum collected tile.")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.naatTested", "NAAT tested").count()
                .meaning("Screened people with a sputum / Truenat (NAAT) test result (1.4).")
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(MISSING_RESULT));
        m.add(metric("rows.yieldPerLakh", "TB yield per lakh screened")
                .percent("TB detected ÷ Screened × 100,000", "TB detected", "Screened")
                .meaning("TB detected for every 100,000 people screened. The base is people screened, not people registered.")
                .rounding(Explanation.ROUND_PCT)
                .recordsCounted(people).dateRule(SCREEN_DATE_RESULTS).filterRules(areas).missingValues(missing));
        m.add(metric("rows.id", "Area id")
                .meaning("The area's id, the same id the filters use, so a row can be opened to see the level below."));
        m.add(metric("rows.mopUpRequired", "Mop-up required")
                .meaning("True when the area's coverage is below mopUpThreshold percent: a mop-up screening round is needed.")
                .formula("Coverage below mopUpThreshold")
                .missingValues("Null when coverage is null (nobody enumerated)."));
        m.add(metric("mopUpThreshold", "Mop-up threshold")
                .meaning("The coverage percent below which an area needs a mop-up round. Set by the server (default 85)."));
        return Explanation.of(
                "Screening, coverage and TB yield for each area one level below the selected area.",
                "Coverage = Screened ÷ Enumerated × 100. Yield per lakh = TB detected ÷ Screened × 100,000.",
                SOURCE, m);
    }

    // ------------------------------------------------------------------ follow-up (Needs action)

    /** GET /api/dashboard/followup: each list's count and ageing, and the district / team splits. */
    static Map<String, Object> followup() {
        String records = "Unique people in the selected area, each counted once: those with a TB screening visit in the "
                + "selected dates, or with dateBasis=registration those registered in the selected dates who have a TB "
                + "screening visit on any date; a step counts as done when any of the person's records shows it.";
        String date = "People are picked by screening visit date inside the selected date range; with "
                + "dateBasis=registration they are picked by registration date instead and their screening visits may be "
                + "on any date. Their status is as of the last data refresh, whatever its date. "
                + "Use dates=all for every open item of the campaign." + DATES_DEFAULT;
        List<Metric> m = new ArrayList<>();
        for (TbIndicatorService.Gap g : TbIndicatorService.GAPS) {
            TbIndicatorService.GapLogic l = TbIndicatorService.GAP_LOGIC.get(g.key());
            if (l == null) continue;
            m.add(metric("lists." + g.key() + ".count", g.label()).count()
                    .meaning(g.rule() + " " + l.sheetBasis())
                    .formula(l.formula())
                    .recordsCounted(records)
                    .eligibility(String.join(" ", l.conditions()))
                    .dateRule(date).filterRules(GEO_FILTERS).missingValues(MISSING_RESULT));
            m.add(metric("lists." + g.key() + ".ageing", g.label() + ": days waiting").count()
                    .meaning(l.ageingRule())
                    .formula("Days waiting = today − " + TbIndicatorService.AGEING_FROM.getOrDefault(g.key(), "lastScreeningDate")
                            + "; buckets 0-7, 8-14, 15-30, 31+")
                    .recordsCounted("The people in this list's count; the buckets add up to it.")
                    .dateRule(date).filterRules(GEO_FILTERS));
        }
        m.add(metric("lists.ageingFrom", "Waiting counted from")
                .meaning("The date each list's waiting days are counted from: lastScreeningDate (the person's last TB "
                        + "screening visit in the selected dates; on any date with dateBasis=registration), tbPositiveDate (first TB Positive result, for noTx) or "
                        + "drtbDiagnosedDate (first RR/MDR-TB diagnosis, for noDrtbTx). A diagnosis record with no date "
                        + "falls back to the last screening visit."));
        m.add(metric("lists.over14Days", "Waiting over 14 days").count()
                .formula("ageing 15-30 + ageing 31+")
                .meaning("People in the list waiting more than 14 days, counted from the date given in ageingFrom."));
        String splitMissing = "Null with a camp status filter or dateBasis=registration.";
        String openItems = "noSputum + noCxr + noNaat + noDrtbTx + noTx";
        m.add(metric("byDistrict", "Follow-up lists by district").count()
                .meaning("Each list's count per district of the person's permanent address, biggest total first.")
                .formula("For each district: each list's count = people in that district meeting the list's rule (same rule as the list's count in lists)")
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        m.add(metric("byDistrict.total", "Open items in the district").count()
                .meaning("The district's list counts added up. A person in two lists (for example presumptive with neither "
                        + "sputum nor chest X-ray) counts once in each, so this is open items, not people.")
                .formula(openItems)
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        m.add(metric("byDistrict.share", "Share of all")
                .meaning("A district's share of one list: its count of the list out of the list's count over all the "
                        + "districts in byDistrict. Not sent by the server; worked out from the byDistrict rows.")
                .percent("District's count of the list ÷ Sum of that list over all districts in byDistrict × 100",
                        "The district's count of the list (for example byDistrict.noSputum)",
                        "Sum of that list's count over all districts in byDistrict")
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        m.add(metric("teamBacklog", "Follow-up lists by block team").count()
                .meaning("Each list's count per camp team (van) that registered the person, biggest total first.")
                .formula("For each camp team: each list's count = people of that team meeting the list's rule (same rule as the list's count in lists)")
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        m.add(metric("teamBacklog.noTx", "Awaiting treatment").count()
                .meaning("People of the camp team with TB detected (2.0) and no treatment start date (not in 3.0). "
                        + TbIndicatorService.GAP_LOGIC.get("noTx").sheetBasis())
                .formula(TbIndicatorService.GAP_LOGIC.get("noTx").formula())
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        m.add(metric("teamBacklog.total", "Open items").count()
                .meaning("The camp team's list counts added up. A person in two lists (for example presumptive with neither "
                        + "sputum nor chest X-ray) counts once in each, so this is open items, not people.")
                .formula(openItems)
                .recordsCounted(records).dateRule(date).filterRules(GEO_FILTERS)
                .missingValues(splitMissing));
        return Explanation.of(
                "People stuck between two steps of the TB cascade, who need follow-up, with how long they have been waiting.",
                "TB not on treatment = 2.0 − 3.0. RR/MDR-TB not on DR-TB treatment = 4.1 − 5.0. Presumptive without "
                        + "sputum or chest X-ray = 1.2 with that step not recorded. NAAT pending = sputum recorded with no result.",
                SOURCE + "; the steps not in the sheet are the dashboard's own rules", m);
    }

    // ------------------------------------------------------------------ matrix

    /** GET /api/dashboard/matrix: the columns of every row (rows are sex and age groups). */
    static Map<String, Object> matrix() {
        String filters = GEO_FILTERS + " Each row is one sex or age group.";
        String eligibility = "Sex rows and age rows each add up to Total. Pregnant women are part of Female and are not added again. "
                + "Age is worked out on the person's registration date.";
        String missing = MISSING_ADDRESS + " People with no sex or no date of birth are shown in the not-recorded rows.";
        List<Metric> m = new ArrayList<>();
        m.add(metric("scr", "Screened").count()
                .meaning("People in this group with a TB screening visit.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE).filterRules(filters).eligibility(eligibility).missingValues(missing));
        m.add(metric("sym", "Symptom screening done").count()
                .meaning("Screened people who answered the TB symptom screening, with or without symptoms.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE).filterRules(filters).eligibility(eligibility).missingValues(missing));
        m.add(metric("cxr", "Chest X-ray done").count()
                .meaning("Screened people who have a chest X-ray result.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(filters).eligibility(eligibility)
                .missingValues(missing + " A blank X-ray result counts as not done."));
        m.add(metric("tn", "Truenat done").count()
                .meaning("Screened people who have a Truenat (sputum) test result.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(filters).eligibility(eligibility)
                .missingValues(missing + " A blank test result counts as not done."));
        m.add(metric("cxrEligible", "Eligible for chest X-ray").count()
                .meaning("People screened for TB (indicator 1.0): they answered the TB symptom screening, with or without symptoms.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE).filterRules(filters).eligibility(eligibility).missingValues(missing));
        m.add(metric("tnEligible", "Eligible for Truenat").count()
                .meaning("People with presumptive TB (indicator 1.2): they reported TB symptoms in the selected dates or their chest X-ray "
                        + "is suggestive of TB.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(filters).eligibility(eligibility)
                .missingValues(missing));
        m.add(metric("symPct", "Symptom screening %")
                .percent("Symptom screening done ÷ Screened × 100", "People who answered the symptom screening", "People screened")
                .meaning("Share of screened people in this group who completed symptom screening.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE).filterRules(filters).eligibility(eligibility).missingValues(missing));
        m.add(metric("cxrPct", "Chest X-ray completion %")
                .percent("Chest X-ray done (1.1) ÷ Screened for TB (1.0) × 100", "People with a chest X-ray result (1.1)",
                        "People screened for TB (1.0)")
                .meaning("Share of people screened for TB who have a chest X-ray result.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(filters).eligibility(eligibility)
                .missingValues(missing + " Rarely above 100, when someone had an X-ray at a visit without a symptom screening answer."));
        m.add(metric("tnPct", "Truenat completion %")
                .percent("Truenat done (1.5) ÷ Presumptive TB (1.2) × 100", "People with a Truenat result (1.5)",
                        "People with presumptive TB (1.2)")
                .meaning("Share of people with presumptive TB who have a Truenat result.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(filters).eligibility(eligibility)
                .missingValues(missing + " Can be above 100 if people who were not presumptive TB were also tested."));
        return Explanation.of(
                "People screened for TB in the selected area and dates, by sex and age group, with how many completed "
                        + "symptom screening, chest X-ray and Truenat testing.",
                "Completion % = People who completed the step ÷ People eligible for the step × 100",
                SOURCE, m);
    }

    // ------------------------------------------------------------------ unscreened

    private static final String ENUMERATED = "Unique people registered with a permanent address village in the selected area, at any registration date.";
    private static final String UNSCREENED_DATE = "Registration at any date; a person counts as screened only with a screening visit "
            + "inside the selected date range." + DATES_DEFAULT;
    private static final String SCREENED_RULE = "Screened means the person answered the TB symptom screening (with or without symptoms) "
            + "in the selected dates.";

    /** Meaning of each unscreened count, by its key in the unscreened response. */
    private static final Map<String, String[]> UNSCREENED = new java.util.LinkedHashMap<>();

    static {
        UNSCREENED.put("enumerated", new String[] {"Registered (enumerated)", "All people registered in the selected area."});
        UNSCREENED.put("reached", new String[] {"Screened", "Registered people who were screened for TB in the selected dates."});
        UNSCREENED.put("total", new String[] {"Not yet screened",
                "Registered people who were not screened for TB in the selected dates (registered − screened)."});
        UNSCREENED.put("male", new String[] {"Not screened: male", "Not-yet-screened people recorded as male."});
        UNSCREENED.put("female", new String[] {"Not screened: female", "Not-yet-screened people recorded as female."});
        UNSCREENED.put("trans", new String[] {"Not screened: transgender", "Not-yet-screened people recorded as transgender."});
        UNSCREENED.put("unknown", new String[] {"Not screened: sex not recorded", "Not-yet-screened people with no sex recorded."});
        UNSCREENED.put("noId", new String[] {"Not screened: no identity", "People without an identity record; not tracked, so always 0."});
        UNSCREENED.put("pregnant", new String[] {"Not screened: pregnant women",
                "Not-yet-screened women recorded as pregnant; part of female, not added again."});
        UNSCREENED.put("children15", new String[] {"Not screened: children ≤15",
                "Not-yet-screened people aged 15 years or under on their registration date, from their date of birth."});
    }

    /** The unscreened count {@code key}, under the response id {@code id}. */
    private static Metric unscreenedMetric(String key, String id) {
        String[] d = UNSCREENED.get(key);
        String missing = key.equals("children15") ? MISSING_ADDRESS + " People with no date of birth are not counted here."
                : MISSING_ADDRESS;
        return metric(id, d[0]).meaning(d[1]).count()
                .formula(key.equals("total") ? "Registered − Screened" : null)
                .recordsCounted(ENUMERATED)
                .dateRule(UNSCREENED_DATE)
                .filterRules(GEO_FILTERS)
                .eligibility(SCREENED_RULE)
                .missingValues(missing);
    }

    /** GET /api/dashboard/unscreened */
    static Map<String, Object> unscreened() {
        return Explanation.of(
                "People registered in the selected area who have not yet been screened for TB in the selected dates, "
                        + "split by sex, pregnancy and age.",
                "Not yet screened = Registered − Screened",
                null, UNSCREENED.keySet().stream().map(k -> k.equals("reached") ? reachedMetric(unscreenedMetric(k, k))
                        : unscreenedMetric(k, k)).toList());
    }

    /** reached counts the screened people only, not every registered one. */
    private static Metric reachedMetric(Metric m) {
        return m.recordsCounted("Unique people registered in the selected area who had a TB screening visit in the selected "
                        + "dates, each counted once.")
                .eligibility("Screened means the person answered Yes to either TB symptom screening question (has symptoms "
                        + "or has no symptoms) in a screening visit in the selected dates. This is indicator 1.0, the same as "
                        + "Screened in the matrix (sym) and in outcomes.");
    }

    // ------------------------------------------------------------------ weekly

    /** GET /api/dashboard/weekly */
    static Map<String, Object> weekly() {
        String date = "Each person is placed in the week (Monday to Sunday) of their screening visit, or of their registration "
                + "if the visit date is missing. Only the last 16 weeks are shown, and the selected date range limits people by registration date.";
        List<Metric> m = List.of(
                metric("weekly.main", "People screened in the week").count()
                        .meaning("Unique people with a TB screening visit in that week.")
                        .recordsCounted("Unique people with a TB screening visit, counted once per week; a person screened in two weeks counts in both.")
                        .dateRule(date)
                        .filterRules(GEO_FILTERS)
                        .missingValues(MISSING_ADDRESS + " Weeks with no screening are not listed."),
                metric("weekly.d", "Week").meaning("The first day in the week on which someone was screened.")
                        .dateRule(date),
                metric("weekly.date", "Week start").meaning("The Monday the week starts on.").dateRule(date),
                metric("weekly.screened", "People screened in the week").count()
                        .meaning("Unique people with a TB screening visit in that week; the same value as main.")
                        .recordsCounted("Unique people with a TB screening visit, counted once per week; a person screened in two weeks counts in both.")
                        .dateRule(date)
                        .filterRules(GEO_FILTERS)
                        .missingValues(MISSING_ADDRESS + " Weeks with no screening are not listed."),
                metric("weekly.cxr", "People with a chest X-ray").count()
                        .meaning("Of the people screened that week, those who have a chest X-ray result.")
                        .recordsCounted("Unique people screened in the week who have a chest X-ray result.")
                        .dateRule(date + " X-ray results have no date of their own here, so the person is placed in the week they were screened.")
                        .filterRules(GEO_FILTERS)
                        .missingValues(MISSING_ADDRESS),
                metric("weekly.presumptive", "Presumptive TB").count()
                        .meaning("Of the people screened that week, those who reported TB symptoms in a screening that week "
                                + "or whose chest X-ray is TB Presumptive or Positive (rule 1.2).")
                        .recordsCounted("Unique people screened in the week who are presumptive TB.")
                        .dateRule(date + " X-ray results have no date of their own here, so the person is placed in the week they were screened.")
                        .filterRules(GEO_FILTERS)
                        .missingValues(MISSING_ADDRESS),
                metric("weekly.partial", "Week in progress")
                        .meaning("True for the week that contains today, whose counts are still growing; false for finished weeks."));
        return Explanation.of(
                "Number of unique people screened for TB each week over the last 16 weeks, oldest week first.",
                null, null, m);
    }

    // ------------------------------------------------------------------ analysis

    /** GET /api/dashboard/analysis: pie slices ("pieId.label") and insight cards (by their title). */
    static Map<String, Object> analysis() {
        String sliceRecords = "Unique people with a TB screening record, registered in the selected area and dates.";
        String sliceDate = REG_DATE;
        String sliceMissing = MISSING_ADDRESS;
        List<Metric> m = new ArrayList<>();

        // Coverage pie: the unscreened counts.
        m.add(metric("cover.Screened", "Screening coverage: Screened").count()
                .meaning("Registered people who were screened for TB in the selected dates.")
                .recordsCounted(ENUMERATED).dateRule(UNSCREENED_DATE).filterRules(GEO_FILTERS).eligibility(SCREENED_RULE)
                .missingValues(MISSING_ADDRESS));
        m.add(metric("cover.Pending screening", "Screening coverage: Pending screening").count()
                .formula("Registered − Screened")
                .meaning("Registered people not yet screened for TB in the selected dates.")
                .recordsCounted(ENUMERATED).dateRule(UNSCREENED_DATE).filterRules(GEO_FILTERS).eligibility(SCREENED_RULE)
                .missingValues(MISSING_ADDRESS));

        // Sex, pathway and symptom pies: the people with a screening record.
        String[][] slices = {
                {"sex.Male", "Screened by sex: Male", "Screened people recorded as male.", null},
                {"sex.Female", "Screened by sex: Female", "Screened people recorded as female.", null},
                {"sex.Transgender", "Screened by sex: Transgender", "Screened people recorded as transgender.", null},
                {"sex.Unknown", "Screened by sex: Unknown", "Screened people with no sex recorded.",
                        "Includes people with no sex on their identity record, and people counted as screened in coverage who are missing from this breakdown."},
                {"path.Screened only", "Diagnostic pathway: Screened only", "Screened people with no chest X-ray, no Truenat test and no TB.",
                        "Includes people counted as screened in coverage who are missing from this breakdown."},
                {"path.X-ray only", "Diagnostic pathway: X-ray only", "People with a chest X-ray but no Truenat test.", null},
                {"path.Truenat, not TB", "Diagnostic pathway: Truenat, not TB", "People tested with Truenat whose result was not TB Positive.", null},
                {"path.TB detected", "Diagnostic pathway: TB detected", "People whose sputum test result is TB Positive.", null},
                {"sym.Symptomatic", "Symptom status: Symptomatic", "Screened people who reported TB symptoms.", null},
                {"sym.No symptoms", "Symptom status: No symptoms", "Screened people who answered No to TB symptoms.", null},
                {"sym.Not recorded", "Symptom status: Not recorded", "Screened people with no symptom answer recorded.",
                        "Includes people with a blank symptom answer, and people counted as screened in coverage who are missing from this breakdown."}};
        for (String[] s : slices) {
            String eligibility = s[0].startsWith("path.")
                    ? "Each person is in exactly one stage: the furthest one they reached." : null;
            m.add(metric(s[0], s[1]).meaning(s[2]).count()
                    .recordsCounted(sliceRecords).dateRule(sliceDate).filterRules(GEO_FILTERS).eligibility(eligibility)
                    .missingValues(s[3] == null ? sliceMissing : sliceMissing + " " + s[3]));
        }

        // Insight cards, by their title (k).
        m.add(metric("Population coverage", "Population coverage")
                .percent("Screened ÷ Registered × 100", "Registered people screened in the selected dates",
                        "Registered people (screened + pending)")
                .meaning("Share of registered people who have been screened for TB.")
                .recordsCounted(ENUMERATED).dateRule(UNSCREENED_DATE).filterRules(GEO_FILTERS).eligibility(SCREENED_RULE)
                .missingValues(MISSING_ADDRESS));
        m.add(metric("Presumptive yield", "Presumptive yield")
                .percent("Presumptive TB ÷ Screened × 100", "People with presumptive TB (1.2)", "People screened (1.0)")
                .meaning("Share of screened people found to be presumptive TB.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(GEO_FILTERS)
                .missingValues(MISSING_RESULT));
        m.add(metric("CXR completion", "CXR completion")
                .percent("Chest X-ray done ÷ Screened × 100", "People with a chest X-ray result (1.1)", "People screened (1.0)")
                .meaning("Share of screened people who have a chest X-ray result.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(GEO_FILTERS)
                .missingValues(MISSING_RESULT));
        m.add(metric("Truenat positivity", "Truenat positivity")
                .percent("TB Positive ÷ Truenat tested × 100", "People with a TB Positive result (2.0)",
                        "People with a Truenat test result (1.5)")
                .meaning("Share of people tested with Truenat who were found TB positive.")
                .recordsCounted(SCREENED_PEOPLE).dateRule(SCREEN_DATE_RESULTS).filterRules(GEO_FILTERS)
                .missingValues(MISSING_RESULT));
        m.add(metric("Largest age group", "Largest age group")
                .meaning("The age band (0–15, 16–30, 31–60, over 60 years) with the most screened people.")
                .formula("The band with the highest count; on a tie, the younger band.")
                .recordsCounted(sliceRecords).dateRule(sliceDate).filterRules(GEO_FILTERS)
                .eligibility("Age is worked out on the person's registration date.")
                .missingValues(MISSING_ADDRESS + " People with no date of birth are left out of the bands."));
        m.add(metric("Pending children ≤15", "Pending children ≤15").count()
                .meaning("Registered children aged 15 years or under who have not been screened yet.")
                .recordsCounted(ENUMERATED).dateRule(UNSCREENED_DATE).filterRules(GEO_FILTERS)
                .eligibility(SCREENED_RULE + " Age is worked out on the registration date from the date of birth.")
                .missingValues(MISSING_ADDRESS + " People with no date of birth are not counted here."));
        return Explanation.of(
                "Pie charts and insight cards for the selected area and dates: screening coverage, who was screened "
                        + "(by sex), how far they went in the diagnostic pathway, symptom status and key percentages.",
                "Slice share = Slice count ÷ Sum of the pie's slices × 100",
                SOURCE, m);
    }

    // ------------------------------------------------------------------ registrations / households / coverage

    private static final String REG_RECORDS = "Unique people registered with a permanent address village in the selected area.";

    static List<Metric> registrationMetrics(String prefix, boolean withRows) {
        List<Metric> m = new ArrayList<>();
        m.add(metric(prefix + "total", "People registered").count()
                .meaning("Unique people registered in the selected area and dates.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS).missingValues(MISSING_ADDRESS));
        m.add(metric(prefix + "screened", "Registered and screened").count()
                .meaning("Registered people who have any TB screening record, at any date.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE + " The screening itself can be on any date.")
                .filterRules(GEO_FILTERS).missingValues(MISSING_ADDRESS));
        m.add(metric(prefix + "pending", "Registered, screening pending").count()
                .formula("People registered − Registered and screened")
                .meaning("Registered people with no TB screening record yet.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS).missingValues(MISSING_ADDRESS));
        m.add(metric(prefix + "days", "Registration days").count()
                .meaning("Number of different days on which at least one person was registered.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS).missingValues(MISSING_ADDRESS));
        m.add(metric(prefix + "latest", "Latest registration").meaning("The most recent registration date.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                .missingValues("Empty when no one is registered."));
        m.add(metric(prefix + "districts", "Districts").count()
                .meaning("Number of different districts in the registered people's permanent addresses.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                .missingValues("A blank district is not counted."));
        m.add(metric(prefix + "teams", "Camp teams").count()
                .meaning("Number of different camp teams that registered these people.")
                .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                .missingValues("People registered without a camp team are not counted here."));
        if (withRows) {
            m.add(metric(prefix + "rows.n", "People registered (row)").count()
                    .meaning("Unique people registered on that day, in that state, district, block and camp team.")
                    .recordsCounted(REG_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                    .missingValues("A blank place or team is shown as —; people with no registration date are not listed."));
        }
        return m;
    }

    private static final String HH_RECORDS = "Unique household IDs of people registered with a permanent address village in the selected area.";

    static List<Metric> householdMetrics(String prefix, boolean withRows) {
        String missing = MISSING_ADDRESS + " People with no household ID are not counted.";
        List<Metric> m = new ArrayList<>();
        m.add(metric(prefix + "total", "Households").count()
                .meaning("Unique households whose first registered member was registered in the selected area and dates; each household once.")
                .recordsCounted(HH_RECORDS).dateRule(REG_DATE + " A household counts once, on the registration date of its first "
                        + "registered member: it falls in the period, area and camp team of that member only.")
                .filterRules(GEO_FILTERS).missingValues(missing));
        m.add(metric(prefix + "days", "Registration days").count()
                .meaning("Number of different days on which a household's first member was registered.")
                .recordsCounted(HH_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS).missingValues(missing));
        m.add(metric(prefix + "latest", "Latest registration").meaning("The most recent registration date of a household's first member.")
                .recordsCounted(HH_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS).missingValues("Empty when no household is found."));
        m.add(metric(prefix + "villages", "Villages").count()
                .meaning("Number of different villages in the permanent addresses of the households' first members.")
                .recordsCounted(HH_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                .missingValues("A blank village is not counted."));
        m.add(metric(prefix + "teams", "Camp teams").count()
                .meaning("Number of different camp teams that registered the households' first members.")
                .recordsCounted(HH_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                .missingValues("Members registered without a camp team are not counted here."));
        if (withRows) {
            m.add(metric(prefix + "rows.n", "Households (row)").count()
                    .meaning("Unique households whose first registered member was registered on that day, in that state, district, block, village and camp team.")
                    .recordsCounted(HH_RECORDS).dateRule(REG_DATE).filterRules(GEO_FILTERS)
                    .missingValues("A blank place or team is shown as —; members with no registration date are not listed."));
        }
        return m;
    }

    /** GET /api/dashboard/registrations */
    static Map<String, Object> registrations() {
        return Explanation.of(
                "People registered in the selected area and dates, how many of them have been screened for TB, "
                        + "and on how many days, districts and camp teams the registrations happened.",
                "Pending = People registered − Registered and screened",
                null, registrationMetrics("", true));
    }

    /** GET /api/dashboard/households */
    static Map<String, Object> households() {
        return Explanation.of(
                "Households of the people registered in the selected area and dates, and on how many days, villages "
                        + "and camp teams they were registered.",
                "Each household is counted once, however many of its members were registered.",
                null, householdMetrics("", true));
    }

    /** GET /api/dashboard/coverage: registrations and households side by side. */
    static Map<String, Object> coverage() {
        List<Metric> m = new ArrayList<>(registrationMetrics("registrations.", false));
        m.addAll(householdMetrics("households.", false));
        return Explanation.of(
                "Registration coverage for the selected area and dates: people registered (screened and pending) and the households they belong to.",
                "Pending = People registered − Registered and screened",
                null, m);
    }

    // ------------------------------------------------------------------ village summary

    /** GET /api/dashboard/village-summary */
    static Map<String, Object> villageSummary() {
        String village = "The selected village only.";
        String campDate = "Camp visits inside the selected date range." + DATES_DEFAULT;
        List<Metric> m = new ArrayList<>();
        m.add(metric("camp.status", "Camp status")
                .meaning("Ongoing if a camp team's last visit day in the village is on or after the last day in the data (the day before the last nightly refresh, or today when the live tables are read); Conducted if all visits are over; "
                        + "No camp if there were no visits in the period.")
                .recordsCounted("Camp team visits recorded in the village.").dateRule(campDate).filterRules(village));
        m.add(metric("camp.actualDays", "Actual camp days").count()
                .meaning("Number of different days on which any camp team visited the village; two teams on the same day count once.")
                .recordsCounted("Camp team visits recorded in the village.").dateRule(campDate).filterRules(village));
        m.add(metric("camp.peopleSeen", "People seen at camps").count()
                .meaning("Unique people seen by each camp in the village, added up over the camps.")
                .recordsCounted("People with a camp visit in the village; a person seen by two camp teams counts once per team.")
                .dateRule(campDate).filterRules(village));
        m.add(metric("households", "Households").count()
                .meaning("Households recorded in the village.")
                .recordsCounted("Household records of the village, at any date.").dateRule("Any date.").filterRules(village)
                .missingValues("Deleted households are not counted."));
        String[][] pop = {
                {"population.enumerated", "Enumerated population", "All people registered with this village as their permanent address."},
                {"population.screened", "Screened", "Enumerated people who were screened for TB in the selected dates."},
                {"population.unscreened", "Unscreened", "Enumerated people not screened for TB in the selected dates."}};
        for (String[] p : pop) {
            m.add(metric(p[0], p[1]).meaning(p[2]).count()
                    .formula(p[0].endsWith("unscreened") ? "Enumerated − Screened" : null)
                    .recordsCounted(ENUMERATED.replace("in the selected area", "in this village"))
                    .dateRule(UNSCREENED_DATE).filterRules(village).eligibility(SCREENED_RULE));
        }
        String[][] unscreened = {{"total", "total"}, {"male", "male"}, {"female", "female"}, {"trans", "transgender"},
                {"unknown", "sexNotRecorded"}, {"pregnant", "pregnantWomen"}, {"children15", "children15OrBelow"}};
        for (String[] u : unscreened) {
            m.add(unscreenedMetric(u[0], "unscreenedBreakdown." + u[1]).filterRules(village)
                    .recordsCounted(ENUMERATED.replace("in the selected area", "in this village")));
        }
        m.add(metric("screenedBreakdown", "Screened breakdown")
                .meaning("The screened population matrix for this village: screened people by sex and age group with symptom "
                        + "screening, chest X-ray and Truenat completion, counted as in the screened matrix.")
                .recordsCounted(SCREENED_PEOPLE.replace("in the selected area", "in this village"))
                .dateRule(SCREEN_DATE_RESULTS).filterRules(village));
        return Explanation.of(
                "Camp and population summary for one village: camp status and days, households, how many registered "
                        + "people were screened for TB in the selected dates, and who is still unscreened.",
                "Unscreened = Enumerated population − Screened",
                null, m);
    }
}
