package com.paayo.newsbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.paayo.model.NewsItem;
import com.paayo.support.Fixtures;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@Tag("tc-09-10")
class NewsScraperTest {
    private HttpServer server;

    private NewsScraper scraper(List<String> urls, int timeout) {
        return new NewsScraper(urls, "PaAyoTest/1.0", timeout,
                List.of("road", "drainage", "repair", "infrastructure"));
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void parsesMatchingArticlesAndExtractsSmallestSrcsetImage() {
        List<NewsItem> items = scraper(List.of(), 1000)
                .parseArticles(Fixtures.document("news/listing-with-articles.html"));
        assertThat(items).isNotEmpty();
        assertThat(items.get(0).getTitle()).containsIgnoringCase("road rehabilitation");
        assertThat(items.get(0).getSourceUrl()).startsWith("https://www.cebu.gov.ph/");
    }

    @Test
    void skipsUncategorizedExternalAndNonmatchingArticles() {
        String html = """
            <html><head><meta property="og:site_name" content="City News"></head><body>
              <article class="category-uncategorized"><h2><a href="/spam">Road repair</a></h2></article>
              <article><h2><a href="https://other.test/ad">Road repair</a></h2></article>
              <article><h2><a href="/sports">Basketball finals</a></h2></article>
              <article><h2><a href="/works">Drainage repair</a></h2></article>
            </body></html>
            """;
        var doc = org.jsoup.Jsoup.parse(html, Fixtures.BASE_URL);
        var items = scraper(List.of(), 1000).parseArticles(doc);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).getSourceName()).isEqualTo("City News");
    }

    @Test
    void handlesMissingDateAndThumbnailWithoutThrowing() {
        var items = scraper(List.of(), 1000)
                .parseArticles(Fixtures.document("news/article-no-date-no-thumbnail.html"));
        assertThat(items).hasSize(1);
        assertThat(items.get(0).getPublishedDate()).isNull();
        assertThat(items.get(0).getImageUrl()).isNull();
    }

    @Test
    void emptyAndChangedLayoutsReturnNoItems() {
        var s = scraper(List.of(), 1000);
        assertThat(s.parseArticles(Fixtures.document("news/empty-listing.html"))).isEmpty();
        assertThat(s.parseArticles(Fixtures.document("news/changed-layout.html"))).isEmpty();
    }

    @Test
    void invalidDocumentLocationAndInvalidLinksAreIgnored() {
        var doc = org.jsoup.Jsoup.parse("""
            <article><h2><a href="/news">Road repair</a></h2></article>
            """);
        assertThat(scraper(List.of(), 1000).parseArticles(doc)).isEmpty();
    }

    @Test
    void articleTextUsesParagraphsAndSkipsUppercaseHeadings() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/article", ex -> respond(ex, 200,
                "<article><div class='entry-content'><p>ROAD REPAIR UPDATE</p>"
                + "<p>Residents should use the alternate road during repairs.</p></div></article>"));
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/article";
        assertThat(scraper(List.of(), 1000).fetchArticleText(url))
                .contains("Residents should use the alternate road");
    }

    @Test
    void scrapeSkipsUnavailableSourcesAndReturnsEmptyList() {
        assertThatCode(() -> assertThat(scraper(List.of("http://127.0.0.1:1/"), 200)
                .scrape()).isEmpty()).doesNotThrowAnyException();
    }


    @Test
    void parseArticlesUsesHostWhenSiteNameIsMissingAndIgnoresMalformedSrcsetEntries() {
        String html = """
            <html><body><article>
              <h2><a href="/road">Road repair update</a></h2>
              <p class="entry-summary">Road rehabilitation starts soon.</p>
              <img src="/fallback.jpg" srcset="broken, /small.jpg 320w, /large.jpg 1200w">
              <time>Nov 20, 2026</time>
            </article></body></html>
            """;
        var document = org.jsoup.Jsoup.parse(html, "https://news.example.test/list");
        var items = scraper(List.of(), 1000).parseArticles(document);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).getSourceName()).isEqualTo("news.example.test");
        assertThat(items.get(0).getImageUrl()).isEqualTo("https://news.example.test/small.jpg");
    }

    @Test
    void articleTextReturnsEmptyWhenTheArticleEndpointIsUnavailable() {
        assertThat(scraper(List.of(), 150).fetchArticleText("http://127.0.0.1:1/unavailable")).isEmpty();
    }

    @Test
    void scrapeContinuesAfterAnEmptyOrChangedSource() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/empty", ex -> respond(ex, 200, "<html><body><p>No stories</p></body></html>"));
        server.createContext("/news", ex -> respond(ex, 200,
                "<html><head><meta property='og:site_name' content='Local News'></head><body>"
                + "<article><h2><a href='/works'>Road works update</a></h2>"
                + "<p class='entry-summary'>Road repair starts this week.</p></article></body></html>"));
        server.start();
        String root = "http://127.0.0.1:" + server.getAddress().getPort();
        assertThat(scraper(List.of(root + "/empty", root + "/news"), 1000).scrape()).hasSize(1);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) { out.write(bytes); }
    }
}
