package com.sep490.slms2026.security;

import com.sep490.slms2026.exception.BusinessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static CustomUserDetails requireCurrentUser() {
        return currentUser().orElseThrow(() -> new BusinessException("Yêu cầu đăng nhập"));
    }

    /**
     * User đang đăng nhập, hoặc rỗng khi chạy trong cron / webhook / startup (không có security context).
     * Dùng thay cho {@code try { requireCurrentUser() } catch (Exception)}, vốn nuốt cả lỗi thật.
     */
    public static Optional<CustomUserDetails> currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof CustomUserDetails details)) {
            return Optional.empty();
        }
        return Optional.of(details);
    }
}
