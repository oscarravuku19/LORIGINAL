package com.loriginal.lft.strategies.lifecycle;

import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shapes JDBC row maps for the API: snake_case columns become camelCase keys, JSON text columns become JSON,
 * timestamps become Instants (ISO-8601 UTC in JSON).
 */
public final class JdbcRows {

    private static final Set<String> JSON_COLUMNS = Set.of("checks", "reasons", "payload", "response", "symbols", "status_counts", "parameters");

    private JdbcRows() {
    }

    public static List<Map<String, Object>> api(List<Map<String, Object>> rows, JsonMapper json) {
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            r.forEach((k, v) -> m.put(camel(k), convert(k, v, json)));
            out.add(m);
        }
        return out;
    }

    private static Object convert(String column, Object v, JsonMapper json) {
        if (v instanceof Timestamp t) return t.toInstant();
        if (v instanceof String s && JSON_COLUMNS.contains(column.toLowerCase())) {
            try {
                return json.readTree(s);
            } catch (RuntimeException e) {
                return s;
            }
        }
        return v;
    }

    static String camel(String snake) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char c : snake.toLowerCase().toCharArray()) {
            if (c == '_') { up = true; continue; }
            b.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return b.toString();
    }
}
