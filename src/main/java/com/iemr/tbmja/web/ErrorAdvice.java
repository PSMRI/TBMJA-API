package com.iemr.tbmja.web;

import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.support.Log;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/** JSON error bodies: 404 not-found, 503 when MySQL is down, else query-failed with the request id. */
@RestControllerAdvice
public class ErrorAdvice {

    private final PageSupport pages;

    public ErrorAdvice(PageSupport pages) {
        this.pages = pages;
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class, HttpRequestMethodNotSupportedException.class})
    public ResponseEntity<Object> notFound(HttpServletRequest req) {
        return ResponseEntity.status(404).body(body("not-found", req));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> fail(Exception err, HttpServletRequest req) {
        int status = err instanceof PageSupport.ApiError a ? a.status : 500;
        Log.error("http.fail", Log.err(err, Map.of("status", status)));
        if (MysqlStatus.isConnError(err)) return ResponseEntity.status(503).body(pages.mysqlDown(req));
        return ResponseEntity.status(HttpStatus.valueOf(status)).body(body("query-failed", req));
    }

    private static Map<String, Object> body(String error, HttpServletRequest req) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", error);
        body.put("req", RequestIdFilter.id(req));
        return body;
    }
}
