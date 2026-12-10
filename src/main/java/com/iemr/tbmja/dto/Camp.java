package com.iemr.tbmja.dto;

import java.time.LocalDate;

/**
 * A camp as AMRIT records it: a camp team (van, db_iemr.m_van.VanID) working in a village. AMRIT
 * has no camp-plan table; each van runs its own laptop (FLW-API stoptb.van.id) and every visit it
 * records lands in db_iemr.i_ben_flow_outreach with vanID, villageID (Nikshay village id) and the
 * visit date. One Camp = one van + one village, over the days it had visits in the period.
 */
public final class Camp {

    private final int vanId;
    private final Integer stateId;
    private final Integer districtId;
    private final Integer tuId;
    private final Integer facilityId;
    private final Integer villageId;
    private final LocalDate startDate;
    private final LocalDate endDate;
    private final int days;
    private final long people;
    private final String syncedAt;

    public Camp(int vanId, Integer stateId, Integer districtId, Integer tuId, Integer facilityId, Integer villageId,
                LocalDate startDate, LocalDate endDate, int days, long people, String syncedAt) {
        this.vanId = vanId;
        this.stateId = stateId;
        this.districtId = districtId;
        this.tuId = tuId;
        this.facilityId = facilityId;
        this.villageId = villageId;
        this.startDate = startDate;
        this.endDate = endDate;
        this.days = days;
        this.people = people;
        this.syncedAt = syncedAt;
    }

    /** "van-village", e.g. "11-70001". */
    public String getId() {
        return vanId + "-" + villageId;
    }

    public int getVanId() { return vanId; }
    public Integer getStateId() { return stateId; }
    public Integer getDistrictId() { return districtId; }
    public Integer getTuId() { return tuId; }
    public Integer getFacilityId() { return facilityId; }
    public Integer getVillageId() { return villageId; }
    /** First day with visits (in the period). */
    public LocalDate getStartDate() { return startDate; }
    /** Last day with visits (in the period). */
    public LocalDate getEndDate() { return endDate; }
    /** Days with at least one visit. */
    public int getDays() { return days; }
    /** Distinct people seen. */
    public long getPeople() { return people; }
    /** Newest i_ben_flow_outreach.SyncedDate of the camp's visits ("yyyy-MM-dd HH:mm:ss"), or null. */
    public String getSyncedAt() { return syncedAt; }
}
