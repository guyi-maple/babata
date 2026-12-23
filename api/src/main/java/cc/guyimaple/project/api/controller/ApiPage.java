package cc.guyimaple.project.api.controller;

import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 兼容页码与游标参数，通过额外一行判断下一页。 */
public final class ApiPage {
    private ApiPage() {}

    /** 校验分页参数，裁剪多查的一条记录并写入下一页游标。 */
    public static <T> ResponseEntity<List<T>> read(Map<String, String> params, BiFunction<Integer, Integer, List<T>> query) {
        boolean legacy = params.containsKey("page") || params.containsKey("size");
        if (legacy && (params.containsKey("cursor") || params.containsKey("limit"))) {
            throw new IllegalArgumentException("Mixed pagination");
        }
        int limit = Integer.parseInt(params.getOrDefault(legacy ? "size" : "limit", "20"));
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid limit");
        long offset = legacy ? (Integer.parseInt(params.getOrDefault("page", "1")) - 1L) * limit
                : Integer.parseInt(params.getOrDefault("cursor", "0"));
        if (offset < 0 || offset > Integer.MAX_VALUE - limit) throw new IllegalArgumentException("Invalid offset");
        // 多取一条判断是否有下一页，避免额外执行总数查询。
        var rows = query.apply(limit + 1, (int) offset);
        var response = ResponseEntity.ok();
        if (rows.size() > limit) {
            response.header("X-Next-Cursor", Long.toString(offset + limit));
            rows = rows.subList(0, limit);
        }
        return response.body(rows);
    }
}
