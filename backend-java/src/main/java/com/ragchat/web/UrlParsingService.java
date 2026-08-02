package com.ragchat.web;

import com.ragchat.common.BadRequestException;
import com.ragchat.pdf.ParsedPage;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;

@Slf4j
@Service
public class UrlParsingService {

    private static final int TIMEOUT_MS = 10_000;

    // Caps how much HTML jsoup will read off the wire - a runaway/huge page
    // shouldn't be able to tie up the ingestion thread pool or blow up
    // memory. 5MB is generous for a portfolio-style page's markup.
    private static final int MAX_BODY_SIZE_BYTES = 5 * 1024 * 1024;

    private static final int MIN_EXTRACTABLE_CHARS = 20;

    private final BrowserRenderingService browserRenderingService;

    public UrlParsingService(BrowserRenderingService browserRenderingService) {
        this.browserRenderingService = browserRenderingService;
    }

    public ParsedWebPage parse(String url) {
        URI uri = validate(url);

        // Plain HTTP GET first - fast, and correct for the majority of
        // pages. Only pay for a headless browser (seconds instead of
        // milliseconds) when that comes back with essentially nothing, which
        // is the signature of a client-side-rendered SPA (the initial HTML
        // is just an empty shell like <div id="root"></div> until its own
        // JavaScript runs).
        FetchResult result = fetchStatic(uri);

        if (result.text().trim().length() < MIN_EXTRACTABLE_CHARS && browserRenderingService.isAvailable()) {
            log.info("URL {} produced near-zero static text ({} chars) - retrying with headless rendering",
                    url, result.text().trim().length());
            result = browserRenderingService.render(uri.toString());
        }

        String title = result.title();
        return new ParsedWebPage(title != null && !title.isBlank() ? title : url,
                List.of(new ParsedPage(1, result.text())));
    }

    private FetchResult fetchStatic(URI uri) {
        Document doc;
        try {
            doc = Jsoup.connect(uri.toString())
                    .userAgent("Mozilla/5.0 (compatible; RagChatBot/1.0; +ingestion)")
                    .timeout(TIMEOUT_MS)
                    .maxBodySize(MAX_BODY_SIZE_BYTES)
                    .followRedirects(true)
                    .get();
        } catch (IOException e) {
            throw new BadRequestException("Could not fetch URL: " + e.getMessage());
        }

        // Strip elements that are never part of the readable content - nav
        // links, scripts and styles turn into noise tokens that dilute the
        // chunk's embedding rather than helping retrieval.
        doc.select("script, style, nav, footer, header, noscript, svg, iframe").remove();

        String title = doc.title();
        String text = doc.body() != null ? doc.body().text() : "";
        return new FetchResult(title, text);
    }

    // Basic SSRF guard: only allow http/https, and reject anything that
    // resolves to a loopback/link-local/private address - the server would
    // otherwise happily fetch http://localhost:8080/actuator or a cloud
    // metadata endpoint on a user's say-so. Not bulletproof against DNS
    // rebinding, but blocks the trivial cases.
    private URI validate(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new BadRequestException("Not a valid URL");
        }

        String scheme = uri.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            throw new BadRequestException("Only http/https URLs are supported");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BadRequestException("Not a valid URL");
        }

        try {
            InetAddress address = InetAddress.getByName(host);
            if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isAnyLocalAddress()) {
                throw new BadRequestException("URLs pointing to internal/private addresses are not allowed");
            }
        } catch (UnknownHostException e) {
            throw new BadRequestException("Could not resolve host: " + host);
        }

        return uri;
    }
}
