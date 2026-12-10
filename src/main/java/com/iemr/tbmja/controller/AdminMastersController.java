package com.iemr.tbmja.controller;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.AdminService;
import com.iemr.tbmja.support.Fmt;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Admin and master tables (employees, facilities, ...). */
@RestController
public class AdminMastersController extends BaseApiController {

    private final AdminService admin;

    public AdminMastersController(PageSupport pages, AdminService admin) {
        super(pages);
        this.admin = admin;
    }

    @GetMapping("/api/admin")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Object> masters(HttpServletRequest req) {
        return respond(req, () -> {
            Filters F = filters(req);
            String tab = F.tab.isEmpty() ? "emp" : F.tab;
            Map<String, Object> data = admin.adminMasters(tab, F.q, F, page(req));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("tab", tab);
            out.putAll(data);
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> r : (List<Map<String, Object>>) data.get("rows")) {
                if (!tab.equals("emp")) {
                    rows.add(r);
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>(r);
                m.put("name", String.join(" ", List.of(r.get("FirstName"), r.get("LastName")).stream()
                        .filter(Num::truthy).map(String::valueOf).toList()));
                m.put("mobile", Num.truthy(r.get("ContactNo")) ? Fmt.maskMob(r.get("ContactNo")) : "—");
                Object st = r.get("StatusID");
                m.put("status", st == null || Num.l(st) == 1 ? "Active" : "Inactive");
                rows.add(m);
            }
            out.put("rows", rows);
            return out;
        });
    }
}
