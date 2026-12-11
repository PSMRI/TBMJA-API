package com.iemr.tbmja.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/** A WHERE fragment, its named params, and an optional JOIN fragment. */
public record SqlPart(String sql, Map<String, Object> params, String joinSql) {

    public SqlPart {
        sql = sql == null ? "" : sql;
        params = params == null ? new LinkedHashMap<>() : params;
        joinSql = joinSql == null ? "" : joinSql;
    }

    public SqlPart(String sql, Map<String, Object> params) {
        this(sql, params, "");
    }

    /** Fresh mutable copy of the params, safe to add more keys to. */
    public Map<String, Object> paramsCopy() {
        return new LinkedHashMap<>(params);
    }
}
