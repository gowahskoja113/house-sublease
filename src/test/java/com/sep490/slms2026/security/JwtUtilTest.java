package com.sep490.slms2026.security;

import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.enums.Role;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JwtUtilTest {

    private static final String SECRET = "unit-test-secret-0123456789-abcdefghijklmnop";

    private JwtUtil jwtUtil;
    private User user;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secretKey", SECRET);
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", 60_000L);
        ReflectionTestUtils.setField(jwtUtil, "refreshExpirationTime", 120_000L);

        user = new User();
        user.setId(UUID.randomUUID());
        user.setUsername("manager01");
        user.setRole(Role.ROLE_MANAGER);
    }

    private CustomUserDetails details() {
        return new CustomUserDetails(user);
    }

    @Test
    void accessTokenIsValidOnlyAsAccessToken() {
        String access = jwtUtil.generateToken(details());

        assertThat(jwtUtil.validateToken(access, details())).isTrue();
        assertThat(jwtUtil.validateRefreshToken(access, details())).isFalse();
    }

    @Test
    void refreshTokenCannotBeUsedAsAccessToken() {
        String refresh = jwtUtil.generateRefreshToken(details());

        assertThat(jwtUtil.validateRefreshToken(refresh, details())).isTrue();
        assertThat(jwtUtil.validateToken(refresh, details())).isFalse();
    }

    @Test
    void bumpingTokenVersionRevokesExistingTokens() {
        String access = jwtUtil.generateToken(details());
        String refresh = jwtUtil.generateRefreshToken(details());

        user.setTokenVersion(1);

        assertThat(jwtUtil.validateToken(access, details())).isFalse();
        assertThat(jwtUtil.validateRefreshToken(refresh, details())).isFalse();
        assertThat(jwtUtil.validateToken(jwtUtil.generateToken(details()), details())).isTrue();
    }

    @Test
    void tokenOfAnotherUserIsRejected() {
        String access = jwtUtil.generateToken(details());
        User other = new User();
        other.setUsername("manager02");
        other.setRole(Role.ROLE_MANAGER);

        assertThat(jwtUtil.validateToken(access, new CustomUserDetails(other))).isFalse();
    }

    @Test
    void tokenIssuedBeforeThisChangeStaysValid() {
        // Token cũ: không có claim typ / ver
        String legacy = Jwts.builder()
                .subject("manager01")
                .claim("role", "ROLE_MANAGER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThat(jwtUtil.validateToken(legacy, details())).isTrue();
        assertThat(jwtUtil.validateRefreshToken(legacy, details())).isFalse();
    }

    @Test
    void expiredOrTamperedTokenIsRejectedWithoutThrowing() {
        ReflectionTestUtils.setField(jwtUtil, "expirationTime", -1_000L);
        String expired = jwtUtil.generateToken(details());

        assertThat(jwtUtil.validateToken(expired, details())).isFalse();
        assertThat(jwtUtil.validateToken("not-a-jwt", details())).isFalse();
    }
}
