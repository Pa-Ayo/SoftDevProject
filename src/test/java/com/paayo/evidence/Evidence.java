/*
 * File:        Evidence.java
 * Module:      Testing
 * Purpose:     Saves the proof of one evidence test: screenshots, video, trace, database records and the result.
 * Responsible: Felix Joshua H. Abing
 */
package com.paayo.evidence;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Tracing;
import com.paayo.testutil.Emulator;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;

/** One folder per test case: what was expected, what happened, and the files that prove it. */
final class Evidence implements AutoCloseable {
    // shortcut: the evidence folder sits beside the project on Felix's laptop; elsewhere these tests are skipped
    static final Path ROOT = Path.of(System.getenv().getOrDefault("EVIDENCE_DIR", "../Pa-Ayo Test Evidence"))
            .toAbsolutePath().normalize();
    private static final String DATABASE = "http://" + Emulator.HOST + "/v1/projects/" + Emulator.PROJECT_ID
            + "/databases/(default)/documents/";
    private static final String VIEWER = "http://127.0.0.1:4000/firestore/default/data/";
    private static Playwright playwright;
    private static Browser browser;

    private final Path dir;
    private final String testCase;
    private final String expected;
    private final List<String> actual = new ArrayList<>();
    private final BrowserContext context;
    private final Page page;
    private boolean passed;
    private int shots;

    private Evidence(String folder, String testCase, String expected, Integer port) throws IOException {
        this.dir = ROOT.resolve(folder);
        this.testCase = testCase;
        this.expected = expected;
        emptyFolder();
        if (port == null) {
            context = null;
            page = null;
            return;
        }
        context = browser().newContext(new Browser.NewContextOptions()
                .setBaseURL("http://localhost:" + port)
                .setViewportSize(1470, 830)
                .setRecordVideoDir(dir)
                .setRecordVideoSize(1470, 830));
        context.tracing().start(new Tracing.StartOptions().setScreenshots(true).setSnapshots(true));
        page = context.newPage();
    }

    /** Skips the evidence tests on machines without the evidence folder. */
    static void requireFolder() {
        Assumptions.assumeTrue(Files.isDirectory(ROOT), "Evidence folder not found: " + ROOT);
    }

    /** Starts a test case that uses the browser. */
    static Evidence withBrowser(String folder, String testCase, String expected, int port) throws IOException {
        return new Evidence(folder, testCase, expected, port);
    }

    /** Starts a test case that needs no browser. */
    static Evidence withoutBrowser(String folder, String testCase, String expected) throws IOException {
        return new Evidence(folder, testCase, expected, null);
    }

    /** The browser tab of this test case. */
    Page page() {
        return page;
    }

    /** Saves a numbered full-page screenshot. */
    void shot(String name) {
        page.screenshot(new Page.ScreenshotOptions().setFullPage(true)
                .setPath(dir.resolve(String.format("%d %s.png", ++shots, name))));
    }

    /** Saves a screenshot of a record in the Firebase Emulator UI (the database viewer), if it is running. */
    void shotViewer(String name, String documentPath) {
        if (!viewerRunning()) {
            return;
        }
        try (BrowserContext viewer = browser().newContext(new Browser.NewContextOptions().setViewportSize(1470, 830))) {
            Page tab = viewer.newPage();
            tab.navigate(VIEWER + documentPath);
            tab.getByText(documentPath.substring(documentPath.lastIndexOf('/') + 1)).first().waitFor();
            tab.waitForTimeout(1500); // shortcut: fixed wait for the viewer to fill its panels
            tab.screenshot(new Page.ScreenshotOptions().setPath(dir.resolve(String.format("%d %s.png", ++shots, name))));
        }
    }

    private static boolean viewerRunning() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(VIEWER)).timeout(java.time.Duration.ofSeconds(1)).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Adds one line to the "Actual" part of the result. */
    void record(String line) {
        actual.add(line);
    }

    /** Saves a text file next to the screenshots. */
    void save(String fileName, String content) throws IOException {
        Files.writeString(dir.resolve(fileName), content, StandardCharsets.UTF_8);
    }

    /** Saves the database record at this path exactly as the database returns it, and returns it. */
    String saveRecord(String fileName, String documentPath) throws IOException, InterruptedException {
        String body = readDatabase(documentPath);
        save(fileName, body);
        return body;
    }

    /** Reads a document or collection from the local database, bypassing the app. */
    static String readDatabase(String documentPath) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(DATABASE + documentPath))
                .header("Authorization", "Bearer owner").build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        return "HTTP " + response.statusCode() + "\n" + response.body();
    }

    /** Deletes one document from the local database. */
    static void deleteRecord(String documentPath) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(DATABASE + documentPath))
                .header("Authorization", "Bearer owner").DELETE().build();
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding());
    }

    /** Marks the test case as passed; call it after the last check. */
    void pass() {
        passed = true;
    }

    /** Stops the recording and writes result.txt. */
    @Override
    public void close() throws IOException {
        if (context != null) {
            context.tracing().stop(new Tracing.StopOptions().setPath(dir.resolve("trace.zip")));
            context.close();
            page.video().saveAs(dir.resolve("video.webm"));
            page.video().delete();
        }
        StringBuilder text = new StringBuilder()
                .append("Test case: ").append(testCase).append('\n')
                .append("Run on:    ").append(ZonedDateTime.now(ZoneId.of("Asia/Manila"))
                        .format(DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a"))).append(" (Philippine time)\n")
                .append("Tools:     JUnit 5, Spring Boot test, Playwright with Chrome, Firestore emulator\n\n")
                .append("Expected:\n  ").append(expected).append("\n\nActual:\n");
        actual.forEach(line -> text.append("  - ").append(line).append('\n'));
        text.append("\nResult:    ").append(passed ? "PASS" : "FAIL (see the console output)").append('\n');
        if (context != null) {
            text.append("\nvideo.webm opens in Chrome. trace.zip opens at https://trace.playwright.dev"
                    + " and replays every step.\n");
        }
        save("result.txt", text.toString());
    }

    /** Closes the shared browser. */
    static void closeBrowser() {
        if (playwright != null) {
            playwright.close();
            playwright = null;
            browser = null;
        }
    }

    // A visible, slowed-down Chrome so the run can be watched; EVIDENCE_HEADLESS=1 hides it.
    private static Browser browser() {
        if (browser == null) {
            playwright = Playwright.create(new Playwright.CreateOptions()
                    .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
            boolean headless = "1".equals(System.getenv("EVIDENCE_HEADLESS"));
            browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                    .setChannel("chrome").setHeadless(headless).setSlowMo(headless ? 0 : 150));
        }
        return browser;
    }

    // Old files of an earlier run would mix with the new proof.
    private void emptyFolder() throws IOException {
        if (dir.getNameCount() - ROOT.getNameCount() < 3) {
            throw new IllegalArgumentException("Only a test case's own folder may be emptied: " + dir);
        }
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    if (!file.equals(dir)) {
                        Files.delete(file);
                    }
                }
            }
        }
        Files.createDirectories(dir);
    }
}
