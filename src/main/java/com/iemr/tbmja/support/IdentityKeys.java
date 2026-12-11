package com.iemr.tbmja.support;

/**
 * Join keys between db_identity.i_beneficiarymapping and its address / details rows.
 *
 * <p>The mapping row stores the van-local serial of its address and details ({@code BenAddressID},
 * {@code BenDetailsId}), not the central primary key. Joining {@code ad.BenAddressID = mp.BenAddressID}
 * therefore picks some other person's row. The real link is {@code VanSerialNo + VanID}; when a van synced
 * the same row more than once, the newest copy is used. Rows created centrally (mapping VanID NULL) and the
 * few van rows with no van match fall back to the central id. Details rows carry {@code BeneficiaryRegID},
 * which is unique and is used first.
 */
public final class IdentityKeys {

    private IdentityKeys() { }

    /**
     * ON condition (without the Deleted check) that ties address alias {@code ad} to exactly one row for
     * mapping alias {@code mp}.
     */
    public static String address(String schema, String ad, String mp) {
        return ad + ".BenAddressID = COALESCE((SELECT MAX(ka.BenAddressID) FROM " + schema + ".i_beneficiaryaddress ka"
                + " WHERE ka.VanSerialNo = " + mp + ".BenAddressID AND ka.VanID = " + mp + ".VanID AND ka.Deleted = 0), "
                + mp + ".BenAddressID)";
    }

    /**
     * EXISTS test: a live mapping (alias {@code mp}) that owns address alias {@code ad} and meets {@code extra}
     * (SQL starting with AND, may be empty). Two indexed EXISTS instead of one OR, so MySQL can use the
     * mapping indexes. Re-synced copies of the same address all count as owned.
     */
    public static String ownerExists(String schema, String ad, String mp, String extra) {
        String from = "SELECT 1 FROM " + schema + ".i_beneficiarymapping " + mp + " WHERE ";
        String tail = " AND " + mp + ".Deleted = 0 " + extra;
        return "(EXISTS (" + from + mp + ".BenAddressID = " + ad + ".VanSerialNo AND " + mp + ".VanID = " + ad + ".VanID" + tail + ")"
                + " OR EXISTS (" + from + mp + ".BenAddressID = " + ad + ".BenAddressID"
                + " AND NOT EXISTS (SELECT 1 FROM " + schema + ".i_beneficiaryaddress ko WHERE ko.VanSerialNo = " + mp
                + ".BenAddressID AND ko.VanID = " + mp + ".VanID AND ko.Deleted = 0)" + tail + "))";
    }

    /**
     * ON condition (without the Deleted check) that ties details alias {@code d} to exactly one row for mapping
     * alias {@code mp}: same BeneficiaryRegID, else the van copy that has no reg id yet, else the central id.
     */
    public static String details(String schema, String d, String mp) {
        return d + ".BeneficiaryDetailsId = COALESCE("
                + "(SELECT MAX(kd.BeneficiaryDetailsId) FROM " + schema + ".i_beneficiarydetails kd"
                + " WHERE kd.BeneficiaryRegID = " + mp + ".BenRegId AND kd.Deleted = 0), "
                + "(SELECT MAX(kv.BeneficiaryDetailsId) FROM " + schema + ".i_beneficiarydetails kv"
                + " WHERE kv.VanSerialNo = " + mp + ".BenDetailsId AND kv.VanID = " + mp + ".VanID"
                + " AND kv.BeneficiaryRegID IS NULL AND kv.Deleted = 0), "
                + mp + ".BenDetailsId)";
    }
}
