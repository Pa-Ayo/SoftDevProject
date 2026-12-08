/*
 * File:        BotEvidenceIT.java
 * Module:      Testing
 * Purpose:     Runs the news bot into the local database and saves the proof of TC-07 to TC-11.
 * Responsible: Felix Joshua H. Abing
 */
package com.paayo.evidence;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.paayo.model.NewsItem;
import com.paayo.newsbot.NewsScheduler;
import com.paayo.newsbot.NewsScraper;
import com.paayo.newsbot.TextParaphraser;
import com.paayo.repository.NewsRepository;
import com.paayo.service.NewsService;
import com.paayo.testutil.Emulator;
import com.paayo.util.FirestoreTypes;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The bot reads copies of the real cebu.gov.ph pages saved on 30 Nov 2026, served by a small test server,
 * so every run gives the same result. The last test also reads the live site.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "pa-ayo.firebase.emulator-host=" + Emulator.HOST,
        "pa-ayo.firebase.project-id=" + Emulator.PROJECT_ID,
        "pa-ayo.cloudinary.url=cloudinary://key:secret@demo",
        "pa-ayo.admin.username=qa.admin",
        "pa-ayo.admin.email=qa.admin@example.com",
        "pa-ayo.admin.password=first-password"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BotEvidenceIT {
    private static final String FOLDER = "03 News bot/B - Bot runs (JUnit + Playwright)/";
    private static final Path SAVED = Evidence.ROOT.resolve("03 News bot/saved pages (30 Nov)");
    private static final String EMPTY_LISTING = "<html><head><meta property=\"og:site_name\" content=\"Province of Cebu\">"
            + "</head><body><p>No posts found.</p></body></html>";
    private static HttpServer site;
    private static HttpServer downSite;
    private static String base;
    private static volatile String extraPage = EMPTY_LISTING;
    private static volatile String changedPage = EMPTY_LISTING;
    private static volatile boolean slow;

    @LocalServerPort
    private int port;
    @Autowired
    private NewsService newsService;
    @Autowired
    private NewsRepository newsRepository;
    @Autowired
    private NewsScraper scraper;
    @Autowired
    private TextParaphraser paraphraser;
    @Value("${pa-ayo.news.max-summary-length}")
    private int maxSummaryLength;
    @Value("${pa-ayo.news.keywords}")
    private List<String> keywords;
    @Value("${pa-ayo.news.user-agent}")
    private String userAgent;
    @Value("${pa-ayo.news.cron}")
    private String cron;
    @MockitoBean
    private JavaMailSender mailSender;

    @DynamicPropertySource
    static void prepare(DynamicPropertyRegistry registry) throws Exception {
        Emulator.clear();
        site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        site.setExecutor(Executors.newCachedThreadPool());
        base = "http://127.0.0.1:" + site.getAddress().getPort();
        site.createContext("/", BotEvidenceIT::serveSavedPage);
        site.createContext("/extra", exchange -> send(exchange, extraPage));
        site.createContext("/changed", exchange -> send(exchange, changedPage));
        site.createContext("/slow", exchange -> {
            if (slow) {
                sleep(12_000);
            }
            send(exchange, EMPTY_LISTING);
        });
        site.start();
        downSite = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        downSite.createContext("/", exchange -> send(exchange, EMPTY_LISTING));
        downSite.start();
        String down = "http://127.0.0.1:" + downSite.getAddress().getPort() + "/news";
        // The broken sources come first, so TC-10 shows the sources after them are still read.
        registry.add("pa-ayo.news.source-urls", () -> String.join(",", base + "/slow", down, base + "/changed",
                base + "/?s=DPWH", base + "/?s=road", base + "/?s=flood", base + "/extra"));
    }

    @BeforeAll
    static void checkSavedPages() {
        Evidence.requireFolder();
        assertThat(SAVED.resolve("cebu-search-flood.html")).exists();
    }

    @AfterAll
    static void stop() {
        Evidence.closeBrowser();
        if (site != null) {
            site.stop(0);
            downSite.stop(0);
        }
    }

    // Serves the saved listing and article pages, with their article links pointed at this server.
    private static void serveSavedPage(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getQuery();
        String path = exchange.getRequestURI().getPath();
        Path file = query != null && query.startsWith("s=") ? SAVED.resolve("cebu-search-" + query.substring(2) + ".html")
                : SAVED.resolve("articles/" + path.split("/")[1] + ".html");
        if (!Files.exists(file)) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        send(exchange, Files.readString(file).replace("href=\"https://www.cebu.gov.ph/", "href=\"" + base + "/"));
    }

    private static void send(HttpExchange exchange, String html) throws IOException {
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String article(String id, String title, String date, String summary) {
        return "<html><head><meta property=\"og:site_name\" content=\"Province of Cebu\"></head><body>"
                + "<article class=\"post category-news\"><h2><a href=\"" + base + "/" + id + "/\">" + title + "</a></h2>"
                + (date == null ? "" : "<span class=\"date\">" + date + "</span>")
                + "<div class=\"entry-summary\">" + summary + "</div></article></body></html>";
    }

    private String table(List<NewsItem> items) {
        return items.stream().map(item -> String.format("%s | %d chars | image: %s | %s%n    summary: %s%n    link: %s",
                        item.getPublishedDate(), item.getSummary().length(), item.getImageUrl() == null ? "none" : "yes",
                        item.getTitle(), item.getSummary(), item.getSourceUrl()))
                .collect(Collectors.joining("\n"));
    }

    /** TC-07: the first run saves at least 2 news items with short summaries, links and thumbnails. */
    @Test
    @Order(1)
    void tc07FirstRunSavesNews() throws Exception {
        try (Evidence proof = Evidence.withBrowser(FOLDER + "TC-07 First run saves news", "TC-07 (FR-06, FR-07)",
                "At least 2 news items saved, each summary at most 300 characters, source link and thumbnail"
                        + " or placeholder shown.", port)) {
            // The app already ran the bot once at startup (UC-05); those items are removed so this run starts empty.
            List<NewsItem> fromStartup = newsRepository.findLatest(50);
            for (NewsItem item : fromStartup) {
                Evidence.deleteRecord("news/" + item.getNewsId());
            }
            proof.record("The bot's automatic run at startup had published " + fromStartup.size()
                    + " items; they were deleted so this run starts from an empty news collection");
            proof.saveRecord("1 database before (news).json", "news");
            int published = newsService.fetchAndPublishNews();
            List<NewsItem> saved = newsRepository.findLatest(50);
            proof.saveRecord("2 database after (news).json", "news");
            proof.save("news saved.txt", table(saved));
            proof.shotViewer("news in the database viewer", "news/" + saved.get(0).getNewsId());

            assertThat(published).isGreaterThanOrEqualTo(2);
            assertThat(saved).hasSize(published).allSatisfy(item -> {
                assertThat(item.getSummary()).isNotBlank().hasSizeLessThanOrEqualTo(maxSummaryLength);
                assertThat(item.getSourceUrl()).startsWith(base);
            });
            proof.record("fetchAndPublishNews() returned " + published + "; the database holds " + saved.size()
                    + " news items");
            proof.record("Longest summary: " + saved.stream().mapToInt(item -> item.getSummary().length()).max().orElse(0)
                    + " characters (limit " + maxSummaryLength + ")");

            Page page = proof.page();
            page.navigate("/");
            for (NewsItem item : saved.subList(0, Math.min(6, saved.size()))) {
                assertThat(page.locator("a[href='" + item.getSourceUrl() + "']").first()).isVisible();
            }
            assertThat(page.locator("main .hot-card")).hasCount(3);
            assertThat(page.locator("aside .news-item")).hasCount(3);
            proof.shot("dashboard shows the bot's news");
            proof.record("Dashboard shows 3 Hot News cards and 3 sidebar items, each with its source link");
            proof.pass();
        }
    }

    /** TC-08 and NFR-11: running the bot again on the same sources adds nothing. */
    @Test
    @Order(2)
    void tc08SecondRunAddsNoDuplicates() throws Exception {
        try (Evidence proof = Evidence.withBrowser(FOLDER + "TC-08 Second run adds no duplicates", "TC-08 (FR-07, NFR-11)",
                "Running the bot again on the same sources creates 0 new documents.", port)) {
            int before = newsRepository.findLatest(50).size();
            Page page = proof.page();
            page.navigate("/admin/login");
            page.getByLabel("Username").fill("qa.admin");
            page.locator("#password").fill("first-password");
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("SIGN IN")).click();
            proof.shot("admin dashboard before the run");
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Fetch Latest News Now")).click();
            assertThat(page.getByText("0 new items")).isVisible();
            proof.shot("admin runs the bot - 0 new items");
            int afterButton = newsRepository.findLatest(50).size();
            int published = newsService.fetchAndPublishNews();
            List<NewsItem> after = newsRepository.findLatest(50);
            proof.saveRecord("database after both runs (news).json", "news");

            assertThat(afterButton).isEqualTo(before);
            assertThat(published).isZero();
            assertThat(after).hasSize(before);
            assertThat(after.stream().map(NewsItem::getSourceUrl).distinct()).hasSize(before);
            proof.record("News items before: " + before + "; after the admin's Fetch button: " + afterButton
                    + "; after a second fetchAndPublishNews(): " + after.size());
            proof.record("Every sourceUrl in the database is different (" + before + " distinct links)");
            proof.pass();
        }
    }

    /** TC-09: an article without a date or picture is saved with today's date and shows the placeholder. */
    @Test
    @Order(3)
    void tc09MissingDateAndPicture() throws Exception {
        try (Evidence proof = Evidence.withBrowser(FOLDER + "TC-09 Missing date and picture", "TC-09 (FR-06)",
                "No exception; the date becomes today (Philippine time); no picture shows the news placeholder.", port)) {
            extraPage = article("9001", "Drainage Clearing Scheduled Along Mandaue Roads", null,
                    "The city will clear clogged drainage canals along major roads this week. "
                            + "Motorists are advised to take other routes.");
            proof.save("test page (no date, no picture).html", extraPage);
            int published = newsService.fetchAndPublishNews();
            NewsItem item = newsRepository.findLatest(1).get(0);
            proof.saveRecord("database record.json", "news/" + item.getNewsId());
            proof.shotViewer("record in the database viewer", "news/" + item.getNewsId());

            assertThat(published).isEqualTo(1);
            assertThat(item.getTitle()).isEqualTo("Drainage Clearing Scheduled Along Mandaue Roads");
            assertThat(item.getPublishedDate()).isEqualTo(FirestoreTypes.today());
            assertThat(item.getImageUrl()).isNull();
            proof.record("1 item saved without an error; publishedDate = " + item.getPublishedDate()
                    + " (today in Manila); imageUrl = null");

            Page page = proof.page();
            page.navigate("/");
            assertThat(page.locator("main .hot-card").first()).containsText("Drainage Clearing Scheduled");
            assertThat(page.locator("main .hot-card").first().locator("img"))
                    .hasAttribute("src", "/images/news-placeholder.png");
            proof.shot("newest news shows the placeholder");
            proof.record("The newest Hot News card shows /images/news-placeholder.png");
            proof.pass();
        }
    }

    /** TC-10 and NFR-03: slow, unreachable and changed sources are logged and skipped; the rest still runs. */
    @Test
    @Order(4)
    void tc10BrokenSourcesAreSkipped() throws Exception {
        try (Evidence proof = Evidence.withBrowser(FOLDER + "TC-10 Slow, down and changed sources",
                "TC-10 (FR-06, NFR-03)", "A source that is unreachable, slower than 10 s or has changed HTML is caught"
                        + " and logged; the remaining sources are processed; the reporting site is unaffected.", port)) {
            slow = true;
            downSite.stop(0);
            changedPage = "<html><body><div class=\"new-layout\"><p>Our news moved to a new page.</p></div></body></html>";
            extraPage = article("9002", "Bridge Repair on Plaridel Street Starts Monday", "November 30, 2026",
                    "Road crews will repair the bridge deck on Plaridel Street. One lane stays open.");
            Logger logger = (Logger) LoggerFactory.getLogger(NewsScraper.class);
            ListAppender<ILoggingEvent> logs = new ListAppender<>();
            logs.start();
            logger.addAppender(logs);
            try {
                long start = System.nanoTime();
                CompletableFuture<Integer> run = CompletableFuture.supplyAsync(newsService::fetchAndPublishNews);

                Page page = proof.page();
                long pageStart = System.nanoTime();
                page.navigate("/");
                long dashboardMs = (System.nanoTime() - pageStart) / 1_000_000;
                assertThat(run).isNotDone();
                proof.shot("site still works while the bot waits for the slow source");
                page.navigate("/reports/new");
                assertThat(page.getByLabel("Report Title*")).isVisible();
                proof.shot("report form still works during the run");

                int published = run.get();
                double seconds = (System.nanoTime() - start) / 1e9;
                List<String> lines = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
                proof.save("bot log.txt", String.join("\n", lines) + "\n");
                proof.saveRecord("database after (news).json", "news");

                assertThat(lines).anyMatch(line -> line.contains("/slow skipped") && line.contains("timed out"));
                assertThat(lines).anyMatch(line -> line.contains("/news skipped") && line.contains("ConnectException"));
                assertThat(lines).anyMatch(line -> line.contains("/changed; check whether its layout changed"));
                assertThat(published).isEqualTo(1);
                assertThat(newsRepository.findLatest(1).get(0).getTitle()).startsWith("Bridge Repair");
                assertThat(seconds).isBetween(10.0, 20.0);
                proof.record("Slow source: skipped after the 10 s timeout (\"timed out\" in the log)");
                proof.record("Unreachable source: skipped (ConnectException in the log)");
                proof.record("Changed page: logged \"check whether its layout changed\"");
                proof.record("The sources after them were still read: 1 new item published (Bridge Repair...)");
                proof.record(String.format("Whole run took %.1f s; the dashboard opened in %d ms while it ran", seconds,
                        dashboardMs));
                proof.pass();
            } finally {
                logger.detachAppender(logs);
                slow = false;
            }
        }
    }

    /** TC-11: summaries never pass the limit, end on a whole word, and blank text gives "". */
    @Test
    @Order(5)
    void tc11SummaryLength() throws Exception {
        try (Evidence proof = Evidence.withoutBrowser(FOLDER + "TC-11 Summary length",
                "TC-11 (FR-07)", "Never longer than 300 characters; cut at a word boundary; null or blank gives \"\".")) {
            String realArticle = scraper.fetchArticleText(base + "/13795/");
            String oneLongSentence = "The provincial engineering office will rehabilitate the drainage system "
                    .repeat(6).trim();
            String[][] inputs = {
                {"real article (Metro Cebu Flood Task Force)", realArticle},
                {"short text", "Road closed for repairs."},
                {"null", null},
                {"blank", "   "},
                {"one very long sentence", oneLongSentence},
                {"one very long word", "x".repeat(450)}};
            StringBuilder table = new StringBuilder();
            for (String[] input : inputs) {
                String summary = paraphraser.paraphrase(input[1]);
                int length = input[1] == null ? 0 : input[1].length();
                table.append(String.format("%s%n  input:  %d chars%n  output: %d chars: \"%s\"%n%n", input[0], length,
                        summary.length(), summary));
                assertThat(summary.length()).isLessThanOrEqualTo(maxSummaryLength);
                proof.record(String.format("%s: %d chars in, %d chars out", input[0], length, summary.length()));
            }
            proof.save("summaries.txt", table.toString());

            assertThat(realArticle).hasSizeGreaterThan(maxSummaryLength);
            assertThat(paraphraser.paraphrase(null)).isEmpty();
            assertThat(paraphraser.paraphrase("   ")).isEmpty();
            String cut = paraphraser.paraphrase(oneLongSentence);
            String kept = cut.substring(0, cut.length() - 3);
            assertThat(cut).endsWith("...");
            assertThat(oneLongSentence).startsWith(kept);
            assertThat(oneLongSentence.charAt(kept.length())).isEqualTo(' ');
            proof.record("The long sentence was cut after a whole word and ends with \"...\"");
            proof.pass();
        }
    }

    /** The spam posts planted on cebu.gov.ph are never published, while its real news is. */
    @Test
    @Order(6)
    void spamOnTheRealPagesIsSkipped() throws Exception {
        try (Evidence proof = Evidence.withoutBrowser(FOLDER + "Spam filter on the real Cebu pages", "Bug fix (spam)",
                "Posts without a category (casino spam planted on cebu.gov.ph) are skipped; real news is kept.")) {
            StringBuilder report = new StringBuilder();
            int kept = 0;
            int spam = 0;
            for (String search : new String[] {"DPWH", "road", "flood"}) {
                File file = SAVED.resolve("cebu-search-" + search + ".html").toFile();
                Document doc = Jsoup.parse(file, "UTF-8", "https://www.cebu.gov.ph/?s=" + search);
                int posts = doc.select("article, .hentry").size();
                int uncategorized = doc.select("article.category-uncategorized, .hentry.category-uncategorized").size();
                List<NewsItem> items = scraper.parseArticles(doc);
                kept += items.size();
                spam += uncategorized;
                report.append(String.format("Search \"%s\": %d posts, %d without a category (skipped), %d kept%n",
                        search, posts, uncategorized, items.size()));
                items.forEach(item -> report.append("   kept: ").append(item.getTitle()).append('\n'));
                doc.select(".category-uncategorized :is(h1, h2, h3, h4) a").stream().limit(3)
                        .forEach(link -> report.append("   skipped: ").append(link.text().length() > 70
                                ? link.text().substring(0, 70) + "..." : link.text()).append('\n'));
                for (NewsItem item : items) {
                    assertThat(doc.select("a[href='" + item.getSourceUrl() + "']").parents()
                            .hasClass("category-uncategorized")).isFalse();
                }
            }
            proof.save("spam filter.txt", report.toString());
            assertThat(spam).isGreaterThan(0);
            assertThat(kept).isGreaterThanOrEqualTo(2);
            proof.record(spam + " spam posts skipped and " + kept + " real articles kept (details in spam filter.txt)");
            proof.pass();
        }
    }

    /** UC-05: the bot runs every day at 6:00 AM Philippine time. */
    @Test
    @Order(7)
    void runsEveryMorning() throws Exception {
        try (Evidence proof = Evidence.withoutBrowser(FOLDER + "Daily schedule", "UC-05 (FR-06)",
                "The bot is scheduled once a day at 6:00 AM, Philippine time.")) {
            Scheduled schedule = NewsScheduler.class.getMethod("runScheduledFetch").getAnnotation(Scheduled.class);
            ZonedDateTime next = ZonedDateTime.now(ZoneId.of("Asia/Manila"));
            StringBuilder runs = new StringBuilder("cron = " + cron + ", zone = " + schedule.zone() + "\nNext runs:\n");
            for (int i = 0; i < 3; i++) {
                next = CronExpression.parse(cron).next(next);
                runs.append("  ").append(next).append('\n');
                assertThat(next.getHour()).isEqualTo(6);
                assertThat(next.getMinute()).isZero();
            }
            proof.save("schedule.txt", runs.toString());
            assertThat(schedule.zone()).isEqualTo("Asia/Manila");
            proof.record("cron " + cron + " in zone Asia/Manila; the next 3 runs are at 6:00 AM (schedule.txt)");
            proof.pass();
        }
    }

    /** TC-07 on the live site: the real bot reads cebu.gov.ph today, into the local database only. */
    @Test
    @Order(8)
    void liveRunOnCebuGovPh() throws Exception {
        try (Evidence proof = Evidence.withBrowser("03 News bot/C - Live run on cebu.gov.ph/Live run today",
                "TC-07 / TC-10 on the live site", "The bot reads the real cebu.gov.ph pages with the 10 s timeout;"
                        + " each source is either read or skipped with a log line; the site keeps working.", port)) {
            for (NewsItem item : newsRepository.findLatest(50)) {
                Evidence.deleteRecord("news/" + item.getNewsId());
            }
            List<String> live = List.of("https://www.cebu.gov.ph/?s=DPWH", "https://www.cebu.gov.ph/?s=road",
                    "https://www.cebu.gov.ph/?s=flood");
            NewsService liveBot = new NewsService(newsRepository,
                    new NewsScraper(live, userAgent, 10_000, keywords), paraphraser);
            Logger logger = (Logger) LoggerFactory.getLogger(NewsScraper.class);
            ListAppender<ILoggingEvent> logs = new ListAppender<>();
            logs.start();
            logger.addAppender(logs);
            try {
                long start = System.nanoTime();
                int published = liveBot.fetchAndPublishNews();
                double seconds = (System.nanoTime() - start) / 1e9;
                List<NewsItem> saved = newsRepository.findLatest(50);
                proof.save("bot log.txt", logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                        .collect(Collectors.joining("\n")) + "\n");
                proof.save("news saved.txt", table(saved));
                proof.saveRecord("database after (news).json", "news");
                proof.record(String.format("Read %s in %.1f s: %d news items saved, %d log warnings", live, seconds,
                        published, logs.list.size()));
                saved.forEach(item -> assertThat(item.getSummary()).hasSizeLessThanOrEqualTo(maxSummaryLength));

                Page page = proof.page();
                page.navigate("/");
                proof.shot("dashboard with today's live news");
                assertThat(page.getByText("Community Reports")).isVisible();
                proof.record("Dashboard opened normally after the live run");
                proof.pass();
            } finally {
                logger.detachAppender(logs);
            }
        }
    }
}
