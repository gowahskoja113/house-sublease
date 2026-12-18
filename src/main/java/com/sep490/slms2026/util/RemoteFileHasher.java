package com.sep490.slms2026.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Tải file (ảnh chứng từ đã upload lên Cloudinary) và tính SHA-256 để phát hiện chứng từ dùng lại.
 *
 * <p>Chỉ tải URL HTTPS thuộc {@code vision.allowed-image-hosts} (mặc định {@code res.cloudinary.com}),
 * có timeout và giới hạn dung lượng. Trước đây server mở bất kỳ URL nào client gửi lên
 * ({@code file:///...}, địa chỉ mạng nội bộ…) — lỗ hổng SSRF — và có thể treo request vô hạn.</p>
 */
@Slf4j
@Component
public class RemoteFileHasher {

    static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final List<String> allowedHosts;
    private final HttpClient httpClient;

    public RemoteFileHasher(@Value("${vision.allowed-image-hosts:res.cloudinary.com}") String allowedHosts) {
        this.allowedHosts = Arrays.stream(allowedHosts.split(","))
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty())
                .toList();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** @return SHA-256 dạng hex, hoặc rỗng nếu URL không được phép hoặc tải lỗi */
    public Optional<String> sha256(String fileUrl) {
        URI uri = allowedUri(fileUrl);
        if (uri == null) {
            log.warn("Bỏ qua kiểm tra trùng chứng từ: URL không thuộc host được phép: {}", fileUrl);
            return Optional.empty();
        }
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() != 200) {
                    log.warn("Không tải được chứng từ {} (HTTP {})", fileUrl, response.statusCode());
                    return Optional.empty();
                }
                return Optional.of(digest(body));
            }
        } catch (IOException e) {
            log.warn("Không tải được chứng từ {}: {}", fileUrl, e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    URI allowedUri(String fileUrl) {
        if (fileUrl == null || fileUrl.isBlank()) {
            return null;
        }
        URI uri;
        try {
            uri = URI.create(fileUrl.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            return null;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean allowed = allowedHosts.stream().anyMatch(h -> host.equals(h) || host.endsWith("." + h));
        return allowed ? uri : null;
    }

    private static String digest(InputStream in) throws IOException {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM thiếu SHA-256", e);
        }
        byte[] buffer = new byte[8192];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) > 0) {
            total += read;
            if (total > MAX_BYTES) {
                throw new IOException("file vượt quá " + MAX_BYTES / 1024 / 1024 + " MB");
            }
            sha256.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(sha256.digest());
    }
}
