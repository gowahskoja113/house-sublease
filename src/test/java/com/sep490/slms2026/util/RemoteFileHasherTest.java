package com.sep490.slms2026.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteFileHasherTest {

    private final RemoteFileHasher hasher = new RemoteFileHasher("res.cloudinary.com");

    @Test
    void allowsHttpsCloudinaryUrls() {
        assertThat(hasher.allowedUri("https://res.cloudinary.com/demo/image/upload/proof.jpg")).isNotNull();
        assertThat(hasher.allowedUri("https://sub.res.cloudinary.com/proof.jpg")).isNotNull();
    }

    @Test
    void blocksUrlsThatWouldLetClientsProbeTheServer() {
        assertThat(hasher.allowedUri("file:///etc/passwd")).isNull();
        assertThat(hasher.allowedUri("http://res.cloudinary.com/proof.jpg")).isNull();
        assertThat(hasher.allowedUri("https://169.254.169.254/latest/meta-data/")).isNull();
        assertThat(hasher.allowedUri("https://localhost:8080/actuator")).isNull();
        assertThat(hasher.allowedUri("https://evilres.cloudinary.com.attacker.io/x.jpg")).isNull();
        assertThat(hasher.allowedUri("https://notres.cloudinary.com/x.jpg")).isNull();
        assertThat(hasher.allowedUri("not a url")).isNull();
        assertThat(hasher.allowedUri(null)).isNull();
    }

    @Test
    void disallowedUrlIsSkippedWithoutNetworkCall() {
        assertThat(hasher.sha256("file:///etc/passwd")).isEmpty();
    }
}
