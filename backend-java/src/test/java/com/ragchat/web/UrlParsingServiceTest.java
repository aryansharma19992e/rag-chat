package com.ragchat.web;

import com.ragchat.common.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UrlParsingServiceTest {

    // Uninitialized (no @PostConstruct call) - fine here since every test
    // triggers the SSRF/scheme guard, which rejects before the browser
    // fallback would ever be consulted.
    private final UrlParsingService service = new UrlParsingService(new BrowserRenderingService());

    @Test
    void rejectsNonHttpSchemes() {
        assertThatThrownBy(() -> service.parse("ftp://example.com/file.txt"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("http/https");
    }

    @Test
    void rejectsMalformedUrls() {
        assertThatThrownBy(() -> service.parse("not a url"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void rejectsLoopbackAddresses() {
        assertThatThrownBy(() -> service.parse("http://localhost:8080/admin"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("internal/private");
    }

    @Test
    void rejectsLoopbackLiteralIp() {
        assertThatThrownBy(() -> service.parse("http://127.0.0.1/"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("internal/private");
    }

    @Test
    void rejectsPrivateNetworkAddresses() {
        assertThatThrownBy(() -> service.parse("http://192.168.1.1/"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("internal/private");
    }

    @Test
    void rejectsLinkLocalCloudMetadataAddress() {
        assertThatThrownBy(() -> service.parse("http://169.254.169.254/latest/meta-data/"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("internal/private");
    }
}
