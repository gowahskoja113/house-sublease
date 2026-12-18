package com.sep490.slms2026.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.Map;

/**
 * Chuyển {@code params} của thông báo (màn hình đích + tham số điều hướng) giữa Map và JSON.
 *
 * <p>Thay cho đoạn {@code new ObjectMapper().writeValueAsString(...)} + {@code catch (Exception) {}}
 * lặp lại ở nhiều service: dùng chung một ObjectMapper và ghi log khi lỗi thay vì im lặng bỏ qua.
 * Lỗi ở đây không được làm hỏng nghiệp vụ chính: thông báo vẫn gửi, chỉ thiếu tham số điều hướng.</p>
 */
@Slf4j
public final class NotificationParams {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };

    private NotificationParams() {
    }

    /** @return JSON, hoặc null nếu {@code params} null hoặc không chuyển được */
    public static String toJson(Object params) {
        if (params == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(params);
        } catch (JsonProcessingException e) {
            log.warn("Không chuyển được params thông báo sang JSON ({}): {}",
                    params.getClass().getSimpleName(), e.getMessage());
            return null;
        }
    }

    /** @return Map, hoặc null nếu chuỗi rỗng hoặc không phải JSON object hợp lệ */
    public static Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            log.warn("params thông báo không phải JSON hợp lệ: {}", e.getMessage());
            return null;
        }
    }
}
