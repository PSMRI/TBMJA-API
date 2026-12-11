package com.iemr.tbmja.controller;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.support.Num;
import com.iemr.tbmja.web.PageSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;

import java.util.function.Supplier;

/**
 * Base class for the JSON controllers. It holds the request plumbing every endpoint shares:
 * the request's filters, the page number, the signed-in user, and the
 * {@link #respond} wrapper (503 when MySQL is down, JSON error bodies with the request id).
 */
public abstract class BaseApiController {

    protected final PageSupport pages;

    protected BaseApiController(PageSupport pages) {
        this.pages = pages;
    }

    /** Query-string filters; no per-user geography limit (see {@link PageSupport#scopedFilters}). */
    protected Filters filters(HttpServletRequest req) {
        return pages.scopedFilters(req);
    }

    protected static int page(HttpServletRequest req) {
        return Num.i(req.getParameter("page"));
    }

    protected static String param(HttpServletRequest req, String name) {
        String v = req.getParameter(name);
        return v == null ? "" : v;
    }

    protected ResponseEntity<Object> respond(HttpServletRequest req, Supplier<Object> handler) {
        return pages.api(req, handler);
    }
}
