package com.sep490.slms2026.util;

import lombok.extern.slf4j.Slf4j;

import java.util.Locale;

/** Đọc tham số lọc dạng enum từ query string. */
@Slf4j
public final class EnumFilters {

    private EnumFilters() {
    }

    /**
     * @return giá trị enum (không phân biệt hoa thường), hoặc null nếu trống / không hợp lệ.
     *         Giá trị không hợp lệ được bỏ qua (không lọc) như trước, nhưng có ghi log để dễ phát hiện
     *         client gửi sai.
     */
    public static <E extends Enum<E>> E parseOrNull(Class<E> type, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("Bỏ qua bộ lọc {} không hợp lệ: '{}'", type.getSimpleName(), raw);
            return null;
        }
    }
}
