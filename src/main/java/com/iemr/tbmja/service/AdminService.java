package com.iemr.tbmja.service;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.dto.SqlPart;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.Limits;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.support.Par;

import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Inventory register and admin master lists (admin.js). */
@Service
public class AdminService {

    /** Exact value in db_iemr.m_servicemaster.ServiceName (ServiceID 12). */
    private static final String SERVICE_NAME = "Stop TB";

    private final NativeQueryRepository db;
    private final GeoService geo;
    private final String I;

    public AdminService(NativeQueryRepository db, GeoService geo) {
        this.db = db;
        this.geo = geo;
        this.I = db.iemrDb();
    }

    private String stopTbPsmSql(String psmCol) {
        return "EXISTS (\n    SELECT 1\n    FROM " + I + ".m_providerservicemapping psm\n"
                + "    JOIN " + I + ".m_servicemaster sm ON sm.ServiceID = psm.ServiceID\n"
                + "    WHERE psm.ProviderServiceMapID = " + psmCol + "\n"
                + "      AND (psm.Deleted = 0 OR psm.Deleted IS NULL)\n"
                + "      AND (sm.Deleted = 0 OR sm.Deleted IS NULL)\n"
                + "      AND sm.ServiceName = :serviceName\n  )";
    }

    private String stopTbUserSql(String userCol) {
        return "EXISTS (\n    SELECT 1\n    FROM " + I + ".m_userservicerolemapping r\n"
                + "    JOIN " + I + ".m_providerservicemapping psm ON psm.ProviderServiceMapID = r.ProviderServiceMapID\n"
                + "    JOIN " + I + ".m_servicemaster sm ON sm.ServiceID = psm.ServiceID\n"
                + "    WHERE r.UserID = " + userCol + "\n"
                + "      AND (r.Deleted = 0 OR r.Deleted IS NULL)\n"
                + "      AND (psm.Deleted = 0 OR psm.Deleted IS NULL)\n"
                + "      AND (sm.Deleted = 0 OR sm.Deleted IS NULL)\n"
                + "      AND sm.ServiceName = :serviceName\n  )";
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> inventorySummary(Filters F) {
        SqlPart fac = geo.facilityWhere(F, "f");
        Map<String, Object> params = fac.params();
        List<Map<String, Object>> none = List.of();

        List<Object> r = Par.all(
                () -> NativeQueryRepository.checked("inventory.facilities", () -> db.iemr(
                        "SELECT f.FacilityID id, f.FacilityName name, f.StoreType type, f.Status status, psm.StateID, f.DistrictID\n"
                                + "       FROM " + I + ".m_facility f\n"
                                + "       LEFT JOIN " + I + ".m_providerservicemapping psm ON psm.ProviderServiceMapID = f.ProviderServiceMapID\n"
                                + "       WHERE " + fac.sql() + "\n       ORDER BY f.FacilityName\n       LIMIT " + Limits.PHIS, params)),
                () -> NativeQueryRepository.checked("inventory.items", () -> db.iemr(
                        "SELECT i.ItemID id, i.ItemName name, i.ItemCode code, c.ItemCategoryName cat, i.Min_Stock minStock, i.ManufacturerID\n"
                                + "       FROM " + I + ".m_item i\n"
                                + "       LEFT JOIN " + I + ".m_itemcategory c ON c.ItemCategoryID = i.ItemCategoryID\n"
                                + "       WHERE i.Deleted = 0\n       ORDER BY i.ItemName\n       LIMIT " + Limits.LIST)),
                () -> NativeQueryRepository.checked("inventory.stock", () -> db.iemr(
                        "SELECT e.FacilityID, e.ItemID, e.BatchNo, e.QuantityInHand qoh, e.ExpiryDate, e.Quantity\n"
                                + "       FROM " + I + ".t_itemstockentry e\n"
                                + "       JOIN " + I + ".m_facility f ON f.FacilityID = e.FacilityID\n"
                                + "       WHERE e.Deleted = 0 AND " + fac.sql() + "\n       LIMIT " + Limits.STOCK_ROWS, params)),
                () -> NativeQueryRepository.checked("inventory.indents", () -> db.iemr(
                        "SELECT i.IndentID id, i.FromFacilityName `from`, i.ToFacilityName `to`, i.RefNo, i.OrderDate date, i.Status status, i.Reason\n"
                                + "       FROM " + I + ".t_indent i\n       WHERE i.Deleted = 0\n         AND (\n"
                                + "           i.FromFacilityID IN (SELECT f.FacilityID FROM " + I + ".m_facility f WHERE " + fac.sql() + ")\n"
                                + "           OR i.ToFacilityID IN (SELECT f.FacilityID FROM " + I + ".m_facility f WHERE " + fac.sql() + ")\n"
                                + "         )\n       ORDER BY i.CreatedDate DESC\n       LIMIT " + Limits.INDENTS, params)),
                () -> NativeQueryRepository.checked("inventory.manufacturers", () -> db.iemr(
                        "SELECT ManufacturerID id, ManufacturerName name FROM " + I + ".m_manufacturer WHERE Deleted = 0 ORDER BY ManufacturerName LIMIT "
                                + Limits.MANUFACTURERS)));

        List<Map<String, Object>> facilities = (List<Map<String, Object>>) r.get(0);
        List<Map<String, Object>> items = (List<Map<String, Object>>) r.get(1);
        List<Map<String, Object>> stock = (List<Map<String, Object>>) r.get(2);
        List<Map<String, Object>> indents = (List<Map<String, Object>>) r.get(3);
        List<Map<String, Object>> manufacturers = (List<Map<String, Object>>) r.get(4);

        record Agg(double[] qoh, LocalDate[] expiry, Object[] expiryRaw) { }
        Map<String, Agg> stockByItem = new LinkedHashMap<>();
        int stockOut = 0, low = 0, expiring = 0;
        LocalDate today = LocalDate.now(Fmt.IST);
        LocalDate soon = today.plusDays(60);

        for (Map<String, Object> s : stock) {
            String k = Num.l(s.get("FacilityID")) + "-" + Num.l(s.get("ItemID"));
            Agg prev = stockByItem.computeIfAbsent(k, x -> new Agg(new double[]{0}, new LocalDate[]{null}, new Object[]{null}));
            prev.qoh()[0] += Num.d(s.get("qoh"));
            LocalDate exp = day(s.get("ExpiryDate"));
            if (exp != null && (prev.expiry()[0] == null || exp.isBefore(prev.expiry()[0]))) {
                prev.expiry()[0] = exp;
                prev.expiryRaw()[0] = s.get("ExpiryDate");
            }
        }

        Map<Long, Map<String, Object>> itemById = new HashMap<>();
        for (Map<String, Object> it : items) itemById.put(Num.l(it.get("id")), it);
        List<Map<String, Object>> register = new ArrayList<>();
        for (Map.Entry<String, Agg> e : stockByItem.entrySet()) {
            String[] ids = e.getKey().split("-");
            long facilityId = Long.parseLong(ids[0]);
            long itemId = Long.parseLong(ids[1]);
            Map<String, Object> it = itemById.get(itemId);
            double qoh = e.getValue().qoh()[0];
            LocalDate expiry = e.getValue().expiry()[0];
            double minStock = it == null ? 0 : Num.d(it.get("minStock"));
            String status = "OK";
            if (qoh == 0) {
                status = "Stock-out";
                stockOut += 1;
            } else if (expiry != null && expiry.isBefore(today)) {
                status = "Expired";
                expiring += 1;
            } else if (expiry != null && !expiry.isAfter(soon)) {
                status = "Near expiry";
                expiring += 1;
            } else if (minStock != 0 && qoh < minStock) {
                status = "Low";
                low += 1;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("facilityId", facilityId);
            row.put("item", it != null && Num.truthy(it.get("name")) ? it.get("name") : "#" + itemId);
            row.put("cat", it != null && Num.truthy(it.get("cat")) ? it.get("cat") : "—");
            row.put("qoh", Fmt.jsNumber(qoh));
            row.put("expiry", e.getValue().expiryRaw()[0]);
            row.put("status", status);
            register.add(row);
            if (register.size() >= Limits.REGISTER) break;
        }

        long open = indents.stream().filter(i -> {
            String s = i.get("status") == null ? "" : String.valueOf(i.get("status"));
            return !List.of("Received", "Rejected", "received", "rejected").contains(s);
        }).count();

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("stockOut", stock.isEmpty() ? 0 : stockOut);
        kpis.put("low", stock.isEmpty() ? 0 : low);
        kpis.put("expiring", stock.isEmpty() ? 0 : expiring);
        kpis.put("openIndents", open);
        kpis.put("emptyStock", stock.isEmpty());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("facilities", facilities);
        out.put("items", items);
        out.put("stock", stock);
        out.put("register", register);
        out.put("indents", indents);
        out.put("manufacturers", manufacturers);
        out.put("kpis", kpis);
        return out;
    }

    private static LocalDate day(Object v) {
        ZonedDateTime z = Fmt.toDate(v);
        return z == null ? null : z.toLocalDate();
    }

    public Map<String, Object> adminMasters(String tab, String q, Filters F, int page) {
        Limits.Window win = Limits.pageWindow(page, Limits.LIST, Limits.LIST, Limits.LIST);
        String like = q != null && !q.isEmpty() ? q + "%" : null;

        if ("emp".equals(tab)) {
            SqlPart g = geo.userGeoSql(F, "u");
            Map<String, Object> params = g.paramsCopy();
            params.put("serviceName", SERVICE_NAME);
            if (like != null) params.put("q", like);
            return fetchRows(win, "SELECT u.UserID id, u.FirstName, u.MiddleName, u.LastName, u.EmployeeID, u.ContactNo, u.UserName,\n"
                    + "              ur.role, u.StatusID\n"
                    + "       FROM " + I + ".m_user u\n"
                    + "       LEFT JOIN (\n"
                    + "         SELECT r.UserID,\n"
                    + "                GROUP_CONCAT(DISTINCT role.RoleName SEPARATOR ', ') AS role\n"
                    + "         FROM " + I + ".m_userservicerolemapping r\n"
                    + "         JOIN " + I + ".m_role role ON role.RoleID = r.RoleID\n"
                    + "         JOIN " + I + ".m_providerservicemapping psm ON psm.ProviderServiceMapID = r.ProviderServiceMapID\n"
                    + "         JOIN " + I + ".m_servicemaster sm ON sm.ServiceID = psm.ServiceID\n"
                    + "         WHERE (r.Deleted = 0 OR r.Deleted IS NULL)\n"
                    + "           AND (role.Deleted = 0 OR role.Deleted IS NULL)\n"
                    + "           AND (psm.Deleted = 0 OR psm.Deleted IS NULL)\n"
                    + "           AND (sm.Deleted = 0 OR sm.Deleted IS NULL)\n"
                    + "           AND sm.ServiceName = :serviceName\n"
                    + "         GROUP BY r.UserID\n"
                    + "       ) ur ON ur.UserID = u.UserID\n"
                    + "       WHERE u.Deleted = 0\n"
                    + "         AND " + stopTbUserSql("u.UserID") + "\n"
                    + "         " + g.sql() + "\n"
                    + "         " + (like != null ? "AND (u.FirstName LIKE :q OR u.LastName LIKE :q OR u.UserName LIKE :q OR ur.role LIKE :q)" : "") + "\n"
                    + "       ORDER BY u.FirstName", params);
        }
        if ("lab".equals(tab)) {
            Map<String, Object> params = new LinkedHashMap<>();
            if (like != null) params.put("q", like);
            return fetchRows(win, "SELECT TestID id, TestName name, TestDesc `desc`, TestFor, IsRadiologyImaging\n"
                    + "       FROM " + I + ".m_labtests\n       WHERE Deleted = 0\n"
                    + "         " + (like != null ? "AND (TestName LIKE :q OR TestDesc LIKE :q OR TestFor LIKE :q)" : "") + "\n"
                    + "       ORDER BY TestName", params);
        }
        if ("mf".equals(tab)) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("serviceName", SERVICE_NAME);
            if (like != null) params.put("q", like);
            return fetchRows(win, "SELECT ManufacturerID id, ManufacturerName name, ManufacturerCode code, CST_GST_No gstin,\n"
                    + "              AddressLine1 city, ContactPerson contact, Status status\n"
                    + "       FROM " + I + ".m_manufacturer mf\n       WHERE mf.Deleted = 0\n"
                    + "         AND " + stopTbPsmSql("mf.ProviderServiceMapID") + "\n"
                    + "         " + (like != null ? "AND (ManufacturerName LIKE :q OR ManufacturerCode LIKE :q)" : "") + "\n"
                    + "       ORDER BY ManufacturerName", params);
        }
        if ("ds".equals(tab)) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("serviceName", SERVICE_NAME);
            if (like != null) params.put("q", like);
            return fetchRows(win, "SELECT SupplierID id, SupplierName name, SupplierCode code, CST_GST_No gstin, DrugLicenseNo licence,\n"
                    + "              AddressLine1 city, PhoneNo1 phone, Status status\n"
                    + "       FROM " + I + ".m_supplier sp\n       WHERE sp.Deleted = 0\n"
                    + "         AND " + stopTbPsmSql("sp.ProviderServiceMapID") + "\n"
                    + "         " + (like != null ? "AND (SupplierName LIKE :q OR SupplierCode LIKE :q)" : "") + "\n"
                    + "       ORDER BY SupplierName", params);
        }
        if ("item".equals(tab)) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("serviceName", SERVICE_NAME);
            if (like != null) params.put("q", like);
            return fetchRows(win, "SELECT i.ItemID id, i.ItemName name, i.ItemCode code, c.ItemCategoryName cat, i.Status status\n"
                    + "       FROM " + I + ".m_item i\n"
                    + "       LEFT JOIN " + I + ".m_itemcategory c ON c.ItemCategoryID = i.ItemCategoryID\n"
                    + "       WHERE i.Deleted = 0\n"
                    + "         AND " + stopTbPsmSql("i.ProviderServiceMapID") + "\n"
                    + "         " + (like != null ? "AND i.ItemName LIKE :q" : "") + "\n"
                    + "       ORDER BY i.ItemName", params);
        }
        if ("att".equals(tab)) {
            SqlPart g = geo.personGeoSql(F, null, "a.VanID", null);
            Map<String, Object> params = g.paramsCopy();
            params.put("serviceName", SERVICE_NAME);
            return fetchRows(win, "SELECT a.UserAttendanceID id, a.UserName, a.SwipedOn, a.VanID, a.IsOut\n"
                    + "       FROM " + I + ".t_userattendance a\n       WHERE a.Deleted = 0\n"
                    + "         AND " + stopTbPsmSql("a.ProviderServiceMapID") + "\n"
                    + "         " + g.sql() + "\n       ORDER BY a.SwipedOn DESC", params);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", new ArrayList<>());
        out.putAll(Limits.pageMeta(0, win.size(), 0));
        return out;
    }

    private Map<String, Object> fetchRows(Limits.Window win, String sql, Map<String, Object> params) {
        List<Map<String, Object>> countRows = NativeQueryRepository.checked("admin.count", () -> db.iemr(Limits.countSqlFromSelect(sql), params));
        Object total = countRows.isEmpty() ? 0 : countRows.get(0).get("total");
        Map<String, Object> meta = Limits.pageMeta(win.page(), win.size(), total);
        List<Map<String, Object>> rows = NativeQueryRepository.checked("admin.rows",
                () -> db.iemr(sql + " LIMIT " + meta.get("size") + " OFFSET " + meta.get("offset"), params));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.putAll(meta);
        return out;
    }
}
