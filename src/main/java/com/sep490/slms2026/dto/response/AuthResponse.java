package com.sep490.slms2026.dto.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
public class AuthResponse {
    /** Access token, gửi kèm header {@code Authorization: Bearer}. */
    private String token;
    /** Dùng cho {@code POST /api/v1/auth/refresh} để lấy access token mới khi token cũ hết hạn. */
    private String refreshToken;
    private String username;
    private String role;
    private boolean isFirstLogin;
}
