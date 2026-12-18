package com.sep490.slms2026.service;

import com.sep490.slms2026.dto.request.AuthRequest;
import com.sep490.slms2026.dto.request.ChangePasswordRequest;
import com.sep490.slms2026.dto.request.RefreshTokenRequest;
import com.sep490.slms2026.dto.response.AuthMeResponse;
import com.sep490.slms2026.dto.response.AuthResponse;

public interface AuthService {
    String register(AuthRequest request);
    AuthResponse login(AuthRequest request);
    AuthMeResponse getMe();
    void changePassword(ChangePasswordRequest request);

    /** Đổi refresh token lấy cặp access + refresh token mới. */
    AuthResponse refresh(RefreshTokenRequest request);

    /** Thu hồi mọi token đã phát cho user hiện tại (đăng xuất khỏi mọi thiết bị). */
    void logoutAll();
}