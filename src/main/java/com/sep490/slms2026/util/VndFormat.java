package com.sep490.slms2026.util;

import java.math.BigDecimal;
import java.util.Locale;

/** Định dạng số tiền VND kiểu Việt Nam: {@code 1234567 → "1.234.567"} (cắt phần lẻ, null → "0"). */
public final class VndFormat {

    private VndFormat() {
    }

    public static String format(BigDecimal amount) {
        if (amount == null) {
            return "0";
        }
        return String.format(Locale.ROOT, "%,d", amount.longValue()).replace(',', '.');
    }
}
