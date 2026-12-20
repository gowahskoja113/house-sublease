package com.sep490.slms2026.service.impl;

import com.sep490.slms2026.dto.request.AuthRequest;
import com.sep490.slms2026.dto.request.ChangePasswordRequest;
import com.sep490.slms2026.dto.request.RefreshTokenRequest;
import com.sep490.slms2026.dto.response.AuthMeResponse;
import com.sep490.slms2026.dto.response.AuthResponse;
import com.sep490.slms2026.entity.Owner;
import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.enums.Role;
import com.sep490.slms2026.enums.UserStatus;
import com.sep490.slms2026.exception.BusinessException;
import com.sep490.slms2026.repository.UserRepository;
import com.sep490.slms2026.security.CustomUserDetailsService;
import com.sep490.slms2026.security.JwtUtil;
import com.sep490.slms2026.service.AuthService;
import com.sep490.slms2026.util.PhoneUtils;
import lombok.AllArgsConstructor;
import io.jsonwebtoken.JwtException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@AllArgsConstructor
public class AuthServiceImpl implements AuthService {

    static final String INVALID_CREDENTIALS = "Sai tên đăng nhập hoặc mật khẩu";
    static final String INVALID_REFRESH_TOKEN = "Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại";

    private final PasswordEncoder passwordEncoder;
    private final CustomUserDetailsService userDetailsService;
    private final UserRepository userRepository;
    private final AuthenticationManager authenticationManager;
    private final JwtUtil jwtUtil;

    @Override
    @Transactional
    public String register(AuthRequest request) {
        if (userRepository.existsByUsername(request.getUsername())) {
            throw new RuntimeException("Username đã tồn tại trên hệ thống!");
        }
        if (userRepository.existsByPhoneNumber(request.getPhoneNumber())) {
            throw new RuntimeException("Số điện thoại này đã được đăng ký!");
        }

        Role userRole = Role.ROLE_TENANT;
        if (request.getRole() != null && !request.getRole().equalsIgnoreCase("ROLE_TENANT")) {
            throw new RuntimeException("Chỉ được phép đăng ký tài khoản khách thuê (ROLE_TENANT) qua cổng này!");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setPhoneNumber(request.getPhoneNumber());
        user.setFullName(request.getFullName()); // <-- Bổ sung field fullName từ Request gửi lên
        user.setStatus(UserStatus.ACTIVE);
        user.setRole(userRole);

        // Khởi tạo thực thể Profile tương ứng (Bây giờ luồng này chỉ tạo profile cho Owner/Tenant...)
        if (userRole == Role.ROLE_OWNER) {
            Owner ownerProfile = new Owner();
            ownerProfile.setUser(user);
            user.setOwnerProfile(ownerProfile);
        }

        userRepository.save(user);
        return "Đăng ký tài khoản thành công!";
    }

    @Override
    public AuthResponse login(AuthRequest request) {
        rejectUnactivatedTenantLogin(request.getUsername());

        // Cùng thông báo với sai mật khẩu: không để lộ username nào có tồn tại
        User user = userRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> new BadCredentialsException(INVALID_CREDENTIALS));

        if (user.getStatus() == UserStatus.DISABLE) {
            // Chỉ người biết đúng mật khẩu mới được biết tài khoản bị khoá; người khác nhận thông báo chung.
            if (user.getPassword() == null || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
                throw new BadCredentialsException(INVALID_CREDENTIALS);
            }
            throw new BusinessException(
                "Tài khoản đã ngừng hoạt động do hợp đồng thuê đã kết thúc. "
              + "Vui lòng liên hệ quản lý nếu bạn cần thuê lại.");
        }

        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getUsername(), request.getPassword())
            );
        } catch (AuthenticationException e) {
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        }

        final UserDetails userDetails = userDetailsService.loadUserByUsername(request.getUsername());
        return issueTokens(userDetails, user.isFirstLogin());
    }

    @Override
    @Transactional(readOnly = true)
    public AuthResponse refresh(RefreshTokenRequest request) {
        String refreshToken = request.getRefreshToken();
        String username;
        try {
            username = jwtUtil.extractUsername(refreshToken);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BadCredentialsException(INVALID_REFRESH_TOKEN);
        }
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new BadCredentialsException(INVALID_REFRESH_TOKEN));
        UserDetails userDetails = userDetailsService.loadUserByUsername(username);
        if (!userDetails.isEnabled() || !jwtUtil.validateRefreshToken(refreshToken, userDetails)) {
            throw new BadCredentialsException(INVALID_REFRESH_TOKEN);
        }
        return issueTokens(userDetails, user.isFirstLogin());
    }

    @Override
    @Transactional
    public void logoutAll() {
        com.sep490.slms2026.security.CustomUserDetails current = com.sep490.slms2026.security.SecurityUtils.requireCurrentUser();
        User user = userRepository.findById(current.getId())
                .orElseThrow(() -> new BadCredentialsException(INVALID_CREDENTIALS));
        user.setTokenVersion(user.getTokenVersion() + 1);
        userRepository.save(user);
    }

    private AuthResponse issueTokens(UserDetails userDetails, boolean firstLogin) {
        String roleName = userDetails.getAuthorities().iterator().next().getAuthority();
        return new AuthResponse(
                jwtUtil.generateToken(userDetails),
                jwtUtil.generateRefreshToken(userDetails),
                userDetails.getUsername(),
                roleName,
                firstLogin);
    }

    /**
     * Tenant mới chưa qua OTP + đặt mật khẩu không được login bằng password
     * (mật khẩu lúc tạo account là random, không phát cho manager/khách).
     */
    private void rejectUnactivatedTenantLogin(String usernameOrPhone) {
        if (!StringUtils.hasText(usernameOrPhone)) {
            return;
        }
        User user = userRepository.findByUsername(usernameOrPhone.trim()).orElse(null);
        if (user == null) {
            try {
                String local = PhoneUtils.normalizeLocal(usernameOrPhone);
                user = userRepository.findByPhoneNumber(local)
                        .or(() -> userRepository.findByPhoneNumber(PhoneUtils.toInternational(local)))
                        .orElse(null);
            } catch (BusinessException ignored) {
                return;
            }
        }
        if (user != null && user.getRole() == Role.ROLE_TENANT && user.isFirstLogin()) {
            throw new BusinessException(
                    "Tài khoản chưa kích hoạt. Vui lòng dùng chức năng Kích hoạt tài khoản (OTP + tạo mật khẩu).");
        }
    }

    @Override
    public AuthMeResponse getMe() {
        com.sep490.slms2026.security.CustomUserDetails userDetails = com.sep490.slms2026.security.SecurityUtils.requireCurrentUser();
        User user = userRepository.findById(userDetails.getId())
                .orElseThrow(() -> new RuntimeException("Không tìm thấy người dùng"));
        return AuthMeResponse.builder()
                .id(user.getId().toString())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .phone(user.getPhoneNumber())
                .email(user.getEmail())
                .role(user.getRole().name())
                .avatarUrl(user.getAvatarUrl())
                .isFirstLogin(user.isFirstLogin())
                .build();
    }

    @Override
    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        com.sep490.slms2026.security.CustomUserDetails userDetails = com.sep490.slms2026.security.SecurityUtils.requireCurrentUser();
        User user = userRepository.findById(userDetails.getId())
                .orElseThrow(() -> new RuntimeException("Không tìm thấy người dùng"));

        if (!passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new BusinessException("Mật khẩu cũ không đúng");
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        user.setFirstLogin(false);
        userRepository.save(user);
    }
}