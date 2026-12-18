package com.sep490.slms2026.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Phát và kiểm tra JWT.
 *
 * <ul>
 *   <li>Access token: gửi kèm mọi request ({@code Authorization: Bearer}), hạn {@code jwt.expiration}.</li>
 *   <li>Refresh token: chỉ dùng cho {@code POST /api/v1/auth/refresh}, hạn {@code jwt.refresh-expiration}.
 *       Claim {@code typ=refresh}; bị từ chối nếu gửi như access token.</li>
 *   <li>Claim {@code ver} = {@code User.tokenVersion}. Tăng version (logout-all) thì mọi token cũ
 *       hết hiệu lực. Token phát trước khi có claim này được coi là version 0.</li>
 * </ul>
 */
@Component
public class JwtUtil {

    static final String CLAIM_TYPE = "typ";
    static final String CLAIM_VERSION = "ver";
    static final String TYPE_ACCESS = "access";
    static final String TYPE_REFRESH = "refresh";

    @Value("${jwt.secret}")
    private String secretKey;

    @Value("${jwt.expiration}")
    private long expirationTime;

    @Value("${jwt.refresh-expiration}")
    private long refreshExpirationTime;

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8));
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /** Access token. */
    public String generateToken(UserDetails userDetails) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("role", userDetails.getAuthorities().iterator().next().getAuthority());
        claims.put(CLAIM_TYPE, TYPE_ACCESS);
        claims.put(CLAIM_VERSION, tokenVersionOf(userDetails));

        if (userDetails instanceof CustomUserDetails) {
            claims.put("userId", ((CustomUserDetails) userDetails).getId());
        }

        return createToken(claims, userDetails.getUsername(), expirationTime);
    }

    public String generateRefreshToken(UserDetails userDetails) {
        Map<String, Object> claims = new HashMap<>();
        claims.put(CLAIM_TYPE, TYPE_REFRESH);
        claims.put(CLAIM_VERSION, tokenVersionOf(userDetails));
        return createToken(claims, userDetails.getUsername(), refreshExpirationTime);
    }

    private String createToken(Map<String, Object> claims, String subject, long validityMillis) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .claims(claims)
                .subject(subject)
                .issuedAt(new Date(now))
                .expiration(new Date(now + validityMillis))
                .signWith(getSigningKey())
                .compact();
    }

    /** Access token hợp lệ cho user: đúng chủ, chưa hết hạn, không phải refresh token, chưa bị thu hồi. */
    public boolean validateToken(String token, UserDetails userDetails) {
        return isValid(token, userDetails, false);
    }

    public boolean validateRefreshToken(String token, UserDetails userDetails) {
        return isValid(token, userDetails, true);
    }

    private boolean isValid(String token, UserDetails userDetails, boolean refresh) {
        try {
            Claims claims = extractAllClaims(token);
            boolean isRefreshToken = TYPE_REFRESH.equals(claims.get(CLAIM_TYPE, String.class));
            return userDetails.getUsername().equals(claims.getSubject())
                    && claims.getExpiration().after(new Date())
                    && isRefreshToken == refresh
                    && versionOf(claims) == tokenVersionOf(userDetails);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }

    private static int versionOf(Claims claims) {
        Number version = claims.get(CLAIM_VERSION, Number.class);
        return version == null ? 0 : version.intValue();
    }

    private static int tokenVersionOf(UserDetails userDetails) {
        return userDetails instanceof CustomUserDetails custom ? custom.getTokenVersion() : 0;
    }
}
