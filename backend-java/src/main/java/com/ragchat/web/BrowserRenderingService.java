package com.ragchat.web;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.WaitUntilState;
import com.ragchat.common.BadRequestException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

// Fallback for the (common) case where a URL is a client-side-rendered SPA -
// jsoup only sees the pre-render HTML shell (often just <div id="root"></div>),
// so this actually launches a headless Chromium, lets the page's own
// JavaScript run, and reads the rendered DOM's visible text. Only invoked
// when the plain jsoup fetch comes back with near-nothing (see
// UrlParsingService), since spinning up a browser is far more expensive
// than a plain HTTP GET.
@Slf4j
@Service
public class BrowserRenderingService {

    private static final int NAV_TIMEOUT_MS = 20_000;

    // Strips the exact same noise elements UrlParsingService strips from
    // the static HTML path, so both paths produce comparably clean text.
    private static final String EXTRACT_TEXT_SCRIPT = """
            () => {
              document.querySelectorAll('script, style, nav, footer, header, noscript, svg, iframe').forEach(el => el.remove());
              return document.body ? document.body.innerText : '';
            }
            """;

    private Playwright playwright;
    private Browser browser;

    // Browser binaries (`playwright install chromium`) might not be present
    // in every environment this runs in - fail soft at startup rather than
    // taking down the whole app, since jsoup-only ingestion still works
    // fine for the majority of (non-SPA) URLs.
    @PostConstruct
    void init() {
        try {
            playwright = Playwright.create();
            browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        } catch (PlaywrightException e) {
            log.warn("Headless browser rendering unavailable (Chromium not installed?) - " +
                    "SPA-style URLs will fail to ingest until `playwright install chromium` is run. Cause: {}",
                    e.getMessage());
            playwright = null;
            browser = null;
        }
    }

    @PreDestroy
    void shutdown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    public boolean isAvailable() {
        return browser != null;
    }

    public FetchResult render(String url) {
        if (browser == null) {
            throw new BadRequestException("This page needs JavaScript to render and headless rendering isn't available on this server");
        }

        try (BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                .setUserAgent("Mozilla/5.0 (compatible; RagChatBot/1.0; +ingestion)"))) {
            Page page = context.newPage();
            page.navigate(url, new Page.NavigateOptions()
                    .setTimeout(NAV_TIMEOUT_MS)
                    .setWaitUntil(WaitUntilState.NETWORKIDLE));

            String title = page.title();
            String text = (String) page.evaluate(EXTRACT_TEXT_SCRIPT);
            return new FetchResult(title, text != null ? text : "");
        } catch (PlaywrightException e) {
            throw new BadRequestException("Could not render URL: " + e.getMessage());
        }
    }
}
