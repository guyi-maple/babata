package cc.guyimaple.project.api;

import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

final class ApiPage {
    private ApiPage() {}

    static <T> ResponseEntity<List<T>> read(Map<String, String> params, BiFunction<Integer, Integer, List<T>> query) {
        boolean legacy = params.containsKey("page") || params.containsKey("size");
        if (legacy && (params.containsKey("cursor") || params.containsKey("limit"))) {
            throw new IllegalArgumentException("Mixed pagination");
        }
        int limit = Integer.parseInt(params.getOrDefault(legacy ? "size" : "limit", "20"));
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid limit");
        long offset = legacy ? (Integer.parseInt(params.getOrDefault("page", "1")) - 1L) * limit
                : Integer.parseInt(params.getOrDefault("cursor", "0"));
        if (offset < 0 || offset > Integer.MAX_VALUE - limit) throw new IllegalArgumentException("Invalid offset");
        var rows = query.apply(limit + 1, (int) offset);
        var response = ResponseEntity.ok();
        if (rows.size() > limit) {
            response.header("X-Next-Cursor", Long.toString(offset + limit));
            rows = rows.subList(0, limit);
        }
        return response.body(rows);
    }
}
