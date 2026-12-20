package com.sep490.slms2026.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sep490.slms2026.entity.User;
import com.sep490.slms2026.enums.Role;
import com.sep490.slms2026.enums.UserStatus;
import com.sep490.slms2026.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Luồng đăng nhập / refresh / thu hồi token qua HTTP thật.
 * Dùng tài khoản demo do DataSeeder tạo (manager01 / 123456). Cần PostgreSQL (DB_URL).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthFlowIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROTECTED = "/api/v1/notifications/unread-count";

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void wrongPasswordAndUnknownUserGetSame401() throws Exception {
        HttpResponse<String> wrongPassword = post("/api/v1/auth/login",
                "{\"username\":\"manager01\",\"password\":\"sai-mat-khau\"}", null);
        HttpResponse<String> unknownUser = post("/api/v1/auth/login",
                "{\"username\":\"khong-ton-tai-xyz\",\"password\":\"sai-mat-khau\"}", null);

        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(unknownUser.statusCode()).isEqualTo(401);
        assertThat(message(wrongPassword)).isEqualTo(message(unknownUser));
    }

    @Test
    void loginRefreshAndLogoutAll() throws Exception {
        JsonNode login = json(post("/api/v1/auth/login",
                "{\"username\":\"manager02\",\"password\":\"123456\"}", null), 200);
        String access = login.get("token").asText();
        String refresh = login.get("refreshToken").asText();
        assertThat(get(PROTECTED, access).statusCode()).isEqualTo(200);

        // refresh token không dùng được như access token
        assertThat(get(PROTECTED, refresh).statusCode()).isNotEqualTo(200);

        JsonNode refreshed = json(post("/api/v1/auth/refresh",
                "{\"refreshToken\":\"" + refresh + "\"}", null), 200);
        String newAccess = refreshed.get("token").asText();
        assertThat(refreshed.get("refreshToken").asText()).isNotBlank();
        assertThat(get(PROTECTED, newAccess).statusCode()).isEqualTo(200);

        assertThat(post("/api/v1/auth/logout-all", "", newAccess).statusCode()).isEqualTo(200);

        assertThat(get(PROTECTED, access).statusCode()).isNotEqualTo(200);
        assertThat(get(PROTECTED, newAccess).statusCode()).isNotEqualTo(200);
        assertThat(post("/api/v1/auth/refresh", "{\"refreshToken\":\"" + refresh + "\"}", null).statusCode())
                .isEqualTo(401);

        // đăng nhập lại vẫn bình thường
        json(post("/api/v1/auth/login", "{\"username\":\"manager02\",\"password\":\"123456\"}", null), 200);
    }

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void disabledAccountIsOnlyRevealedToSomeoneWhoKnowsThePassword() throws Exception {
        String username = "it-disabled-" + System.nanoTime();
        User user = new User();
        user.setUsername(username);
        user.setFullName("Khách đã trả phòng");
        user.setPhoneNumber("08" + String.format("%08d", java.util.concurrent.ThreadLocalRandom.current().nextInt(100_000_000)));
        user.setPassword(passwordEncoder.encode("dung-mat-khau"));
        user.setRole(Role.ROLE_TENANT);
        user.setStatus(UserStatus.DISABLE);
        user.setFirstLogin(false); // đã kích hoạt trước đó, HĐ kết thúc nên bị khoá
        userRepository.save(user);

        HttpResponse<String> wrongPassword = post("/api/v1/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"sai-mat-khau\"}", null);
        HttpResponse<String> unknownUser = post("/api/v1/auth/login",
                "{\"username\":\"khong-ton-tai-xyz\",\"password\":\"sai-mat-khau\"}", null);
        assertThat(wrongPassword.statusCode()).isEqualTo(401);
        assertThat(message(wrongPassword)).isEqualTo(message(unknownUser));

        HttpResponse<String> rightPassword = post("/api/v1/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"dung-mat-khau\"}", null);
        assertThat(rightPassword.statusCode()).isEqualTo(422); // BusinessException → 422
        assertThat(message(rightPassword)).contains("ngừng hoạt động");
    }

    @Test
    void garbageRefreshTokenGets401() throws Exception {
        assertThat(post("/api/v1/auth/refresh", "{\"refreshToken\":\"abc\"}", null).statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> post(String path, String body, String token) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static JsonNode json(HttpResponse<String> response, int expectedStatus) throws IOException {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        return JSON.readTree(response.body());
    }

    private static String message(HttpResponse<String> response) throws IOException {
        return JSON.readTree(response.body()).get("message").asText();
    }
}
