package com.iemr.tbmja.web;

import com.iemr.tbmja.support.Log;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/** x-request-id in/out, MDC for JSON logs, and a morgan-style access line. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String ATTR = "reqId";
    private static final Logger ACCESS = LoggerFactory.getLogger("tbmja.access");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String reqId = req.getHeader("x-request-id");
        if (reqId == null || reqId.isBlank()) reqId = UUID.randomUUID().toString().substring(0, 8);
        req.setAttribute(ATTR, reqId);
        res.setHeader("x-request-id", reqId);
        // path only: the query string can hold personal data (a name searched in q), so it is never logged
        String url = req.getRequestURI();
        MDC.put(Log.REQ, reqId);
        MDC.put(Log.METHOD, req.getMethod());
        MDC.put(Log.PATH, url);
        long started = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            double ms = (System.nanoTime() - started) / 1_000_000.0;
            String line = String.format("%s %s %s %s %d %.3f ms", reqId, req.getRemoteAddr(), req.getMethod(), url,
                    res.getStatus(), ms);
            ACCESS.info(line);
            MDC.clear();
        }
    }

    public static String id(HttpServletRequest req) {
        Object v = req.getAttribute(ATTR);
        return v == null ? "-" : String.valueOf(v);
    }
}
