package com.iemr.tbmja.controller;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.service.AdminService;
import com.iemr.tbmja.support.Limits;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stock register and indents. */
@RestController
public class InventoryController extends BaseApiController {

    private final AdminService admin;

    public InventoryController(PageSupport pages, AdminService admin) {
        super(pages);
        this.admin = admin;
    }

    @GetMapping("/api/inventory")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Object> inventory(HttpServletRequest req) {
        return respond(req, () -> {
            Filters F = filters(req);
            Map<String, Object> inv = admin.inventorySummary(F);
            String tab = "ind".equals(F.tab) ? "ind" : "stock";
            List<Object> register = (List<Object>) inv.get("register");
            List<Object> items = (List<Object>) inv.get("items");
            List<Object> indents = (List<Object>) inv.get("indents");
            List<Object> source = tab.equals("ind") ? indents : !register.isEmpty() ? register : items;
            Map<String, Object> meta = Limits.pageMeta(page(req), Limits.LIST, source.size());
            int off = Num.i(meta.get("offset"));
            int size = Num.i(meta.get("size"));
            List<Object> paged = source.subList(Math.min(off, source.size()), Math.min(off + size, source.size()));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kpis", inv.get("kpis"));
            out.put("facilities", ((List<?>) inv.get("facilities")).size());
            out.put("itemCount", items.size());
            out.put("items", tab.equals("stock") && register.isEmpty() ? paged : List.of());
            out.put("register", tab.equals("stock") && !register.isEmpty() ? paged : List.of());
            out.put("indents", tab.equals("ind") ? paged : List.of());
            out.put("tab", tab);
            out.putAll(meta);
            return out;
        });
    }
}
