/*
 * File:        BackendEvidenceIT.java
 * Module:      Testing
 * Purpose:     Drives the site in Chrome and saves the database records that prove TC-01 to TC-06, TC-12, TC-14, TC-16 and TC-17.
 * Responsible: Felix Joshua H. Abing
 */
package com.paayo.evidence;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.microsoft.playwright.APIResponse;
import com.microsoft.playwright.Dialog;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.FilePayload;
import com.microsoft.playwright.options.FormData;
import com.microsoft.playwright.options.RequestOptions;
import com.paayo.model.Admin;
import com.paayo.model.Category;
import com.paayo.model.Report;
import com.paayo.model.ReportStatus;
import com.paayo.repository.AdminRepository;
import com.paayo.repository.ReportRepository;
import com.paayo.testutil.Emulator;
import com.paayo.testutil.Photos;
import com.paayo.util.FirestoreTypes;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Runs on the sample data in the local database; email and Cloudinary are replaced by test doubles. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "pa-ayo.firebase.emulator-host=" + Emulator.HOST,
        "pa-ayo.firebase.project-id=" + Emulator.PROJECT_ID,
        "pa-ayo.news.source-urls=",
        "pa-ayo.admin.username=qa.admin",
        "pa-ayo.admin.email=qa.admin@example.com",
        "pa-ayo.admin.password=first-password"})
@ActiveProfiles("seed")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BackendEvidenceIT {
    private static final String DATABASE = "04 Database/B - Backend runs (JUnit + Playwright)/";
    private static final String SECURITY = "05 Security/B - Security runs (JUnit + Playwright)/";
    private static final String TITLE = "Sidewalk Garbage Pile";
    private static final String LOCATION = "Plaridel St., Alang-Alang, Mandaue";
    private static final List<String> cloudinaryCalls = new CopyOnWriteArrayList<>();
    private static HttpServer cloudinary;
    private static String reportId;

    @LocalServerPort
    private int port;
    @Autowired
    private ReportRepository reports;
    @Autowired
    private AdminRepository admins;
    @MockitoBean
    private JavaMailSender mailSender;

    @DynamicPropertySource
    static void prepare(DynamicPropertyRegistry registry) throws Exception {
        Emulator.clear();
        cloudinary = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        String base = "http://127.0.0.1:" + cloudinary.getAddress().getPort();
        cloudinary.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            cloudinaryCalls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            byte[] body = exchange.getRequestMethod().equals("POST")
                    ? ("{\"secure_url\":\"" + base + "/pa-ayo/photo.png\"}").getBytes(StandardCharsets.UTF_8) : samplePhoto();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        cloudinary.start();
        registry.add("pa-ayo.cloudinary.url", () -> "cloudinary://key:secret@demo?upload_prefix=" + base);
    }

    private static byte[] samplePhoto() throws IOException {
        try (InputStream in = BackendEvidenceIT.class.getResourceAsStream("/static/images/samples/roadworks.png")) {
            return in.readAllBytes();
        }
    }

    @BeforeAll
    static void checkFolder() {
        Evidence.requireFolder();
    }

    @AfterAll
    static void stop() {
        Evidence.closeBrowser();
        if (cloudinary != null) {
            cloudinary.stop(0);
        }
    }

    private static void fillForm(Page page, String title, String location, String description) {
        page.getByLabel("Report Title*").fill(title);
        page.getByLabel("Issue Category*").selectOption("SANITATION");
        page.getByLabel("Location*").fill(location);
        page.getByLabel("Description*").fill(description);
    }

    private static void submit(Page page) {
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Submit Report")).click();
    }

    private static void logIn(Page page, String username, String password) {
        page.navigate("/admin/login");
        page.getByLabel("Username").fill(username);
        page.locator("#password").fill(password);
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("SIGN IN")).click();
    }

    private int reportCount() {
        return reports.findAll().size();
    }

    private long uploads() {
        return cloudinaryCalls.stream().filter(call -> call.startsWith("POST") && call.endsWith("/upload")).count();
    }

    // The sample data has its own "Sidewalk Garbage Pile", so the test's report is told apart by its location.
    private Report findTestReport() {
        return reports.findAll().stream().filter(report -> report.getTitle().equals(TITLE)
                && report.getLocation().equals(LOCATION)).findFirst().orElseThrow();
    }

    private static Locator adminRow(Page page) {
        return page.locator("tbody tr").filter(new Locator.FilterOptions()
                .setHas(page.locator("select[form='status-" + reportId + "']")));
    }

    private static Locator publicCard(Page page) {
        return page.locator(".card").filter(new Locator.FilterOptions().setHasText(TITLE))
                .filter(new Locator.FilterOptions().setHasText("Plaridel St., Alang-Alang"));
    }

    private Report find(String title) {
        return reports.findAll().stream().filter(report -> report.getTitle().equals(title)).findFirst().orElseThrow();
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    /** TC-12: 30+ reports, 10 or more per category, with and without photos, fill the 4-column grid. */
    @Test
    @Order(1)
    void tc12ThirtyReportsAreStored() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-12 30+ reports stored", "TC-12 (FR-03, FR-04, NFR-04)",
                "At least 30 reports (10 per category, with photos and placeholders) are stored and shown in a"
                        + " 4-column grid.", port)) {
            List<Report> all = reports.findAll();
            StringBuilder counts = new StringBuilder();
            for (Category category : Category.values()) {
                int count = reports.findByCategory(category).size();
                counts.append(category).append(": ").append(count).append(" reports\n");
                assertThat(count).isGreaterThanOrEqualTo(10);
            }
            long withPhoto = all.stream().filter(report -> report.getImageUrl() != null).count();
            counts.append("With a photo: ").append(withPhoto).append(", with the placeholder: ")
                    .append(all.size() - withPhoto).append('\n');
            proof.save("reports per category.txt", counts.toString());
            proof.saveRecord("all reports in the database.json", "reports?pageSize=300");
            assertThat(all).hasSizeGreaterThanOrEqualTo(30);
            assertThat(withPhoto).isPositive().isLessThan(all.size());
            proof.record(all.size() + " reports stored: " + counts.toString().trim().replace('\n', ';').replace(";", "; "));

            Page page = proof.page();
            page.navigate("/");
            int columns = ((String) page.locator(".grid").last()
                    .evaluate("g => getComputedStyle(g).gridTemplateColumns")).split(" ").length;
            assertThat(page.locator(".card").count()).isEqualTo(all.size());
            assertThat(columns).isEqualTo(4);
            proof.shot("all reports in the 4-column grid");
            proof.record("Dashboard shows all " + all.size() + " cards in " + columns + " columns");
            proof.pass();
        }
    }

    /** TC-01 and TC-16b: the SRS sample report is saved with the right fields and appears first. */
    @Test
    @Order(2)
    void tc01ValidReportIsSaved() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-01 Valid report is saved", "TC-01 (FR-01 to FR-04), TC-16b",
                "Saved with the title, imageUrl = null, status REPORTED and createdAt = updatedAt; redirect to /;"
                        + " the card appears first with the default placeholder.", port)) {
            int before = reportCount();
            Page page = proof.page();
            page.navigate("/");
            page.locator(".header-cta").click();
            fillForm(page, TITLE, LOCATION, "Uncollected garbage pile blocking sidewalk");
            proof.shot("form filled with the SRS test data");
            long start = System.nanoTime();
            submit(page);
            assertThat(page).hasURL("http://localhost:" + port + "/");
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertThat(page.getByRole(AriaRole.STATUS)).containsText("Your report was submitted");
            Locator first = page.locator(".card").first();
            assertThat(first).containsText(TITLE);
            assertThat(first.locator("img")).hasAttribute("src", "/images/report-placeholder.png");
            proof.shot("card appears first with the placeholder");

            Report saved = findTestReport();
            reportId = saved.getReportId();
            proof.saveRecord("database record.json", "reports/" + reportId);
            proof.shotViewer("record in the database viewer", "reports/" + reportId);
            assertThat(reportCount()).isEqualTo(before + 1);
            assertThat(saved.getCategory()).isEqualTo(Category.SANITATION);
            assertThat(saved.getImageUrl()).isNull();
            assertThat(saved.getStatus()).isEqualTo(ReportStatus.REPORTED);
            assertThat(saved.getCreatedAt()).isEqualTo(saved.getUpdatedAt());
            proof.record("Reports in the database: " + before + " before, " + reportCount() + " after (1 new document)");
            proof.record("Saved: category SANITATION, imageUrl null, status REPORTED, createdAt = updatedAt = "
                    + saved.getCreatedAt());
            proof.record("Redirected to / and the card is first with report-placeholder.png");
            proof.record("Submit to dashboard took " + millis + " ms (target 2 s, local database)");
            proof.pass();
        }
    }

    /** TC-02: an empty form shows four inline errors and writes nothing. */
    @Test
    @Order(3)
    void tc02EmptyFormIsBlocked() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-02 Empty form is blocked", "TC-02 (FR-08)",
                "Blocked; inline errors shown; 0 database writes.", port)) {
            int before = reportCount();
            Page page = proof.page();
            page.navigate("/reports/new");
            submit(page);
            Locator errors = page.locator(".field-error:not(:empty)");
            assertThat(errors).hasCount(4);
            proof.shot("four inline errors");
            assertThat(reportCount()).isEqualTo(before);
            proof.record("Inline errors: " + errors.allInnerTexts());
            proof.record("Reports in the database: " + before + " before and after (0 writes)");
            proof.pass();
        }
    }

    /** TC-03: with the browser checks removed, the server still refuses blank and too-long fields. */
    @Test
    @Order(4)
    void tc03ServerRejectsBadFields() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-03 Server rejects bad fields", "TC-03 (FR-08)",
                "Whitespace-only fields, a 101-character title, a 201-character location and a 1001-character"
                        + " description are rejected by the server; no document saved.", port)) {
            int before = reportCount();
            Page page = proof.page();
            page.route("**/js/report-form.js", Route::abort);
            String[][] cases = {
                {"whitespace only", "   ", "   ", "   "},
                {"too long", "T".repeat(101), "L".repeat(201), "D".repeat(1001)}};
            for (String[] input : cases) {
                page.navigate("/reports/new");
                // Turns off the browser's own checks, as a hand-made request would.
                page.evaluate("() => { const f = document.forms[0]; f.noValidate = true;"
                        + " f.querySelectorAll('[maxlength]').forEach(e => e.removeAttribute('maxlength')); }");
                fillForm(page, input[1], input[2], input[3]);
                submit(page);
                Locator errors = page.locator(".field-error:not(:empty)");
                assertThat(errors).hasCount(3);
                proof.shot("server errors - " + input[0]);
                proof.record(input[0] + ": server answered " + errors.allInnerTexts());
            }
            assertThat(reportCount()).isEqualTo(before);
            proof.record("Reports in the database: " + before + " before and after (no document saved)");
            proof.pass();
        }
    }

    /** TC-04: the Roadworks filter shows only roadworks; an unknown category shows everything. */
    @Test
    @Order(5)
    void tc04FilterByCategory() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-04 Filter by category", "TC-04 (FR-02, FR-09)",
                "Only ROADWORKS shown; ?category=INVALID falls back to All.", port)) {
            Page page = proof.page();
            page.navigate("/");
            page.locator(".pills a[href*='category=ROADWORKS']").click();
            assertThat(page).hasURL(Pattern.compile(".*category=ROADWORKS"));
            int roadworks = reports.findByCategory(Category.ROADWORKS).size();
            assertThat(page.locator(".card")).hasCount(roadworks);
            assertThat(page.locator(".card .badge-sanitation, .card .badge-electrical")).hasCount(0);
            proof.shot("roadworks only");
            proof.record("Roadworks filter: " + roadworks + " cards, all Roadworks (database has " + roadworks + ")");

            page.navigate("/?category=INVALID");
            int all = reportCount();
            assertThat(page.locator(".card")).hasCount(all);
            proof.shot("invalid category shows all reports");
            proof.record("?category=INVALID: all " + all + " reports shown, no error page");
            proof.pass();
        }
    }

    /** TC-05: the admin moves the report to IN_PROGRESS and RESOLVED; createdAt never changes. */
    @Test
    @Order(6)
    void tc05AdminChangesTheStatus() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-05 Admin changes the status", "TC-05 (FR-05)",
                "status and updatedAt updated; createdAt unchanged; the public badge matches.", port)) {
            Report original = reports.findById(reportId);
            proof.saveRecord("1 database before (REPORTED).json", "reports/" + reportId);
            Page page = proof.page();
            logIn(page, "qa.admin", "first-password");
            proof.shot("admin dashboard");
            Report previous = original;
            int step = 2;
            for (ReportStatus status : new ReportStatus[] {ReportStatus.IN_PROGRESS, ReportStatus.RESOLVED}) {
                Locator row = adminRow(page);
                row.locator("select").selectOption(status.name());
                row.getByText("Update Status").click();
                assertThat(page.getByText("Status updated successfully")).isVisible();
                proof.shot("status changed to " + status);
                proof.saveRecord(step++ + " database after " + status + ".json", "reports/" + reportId);
                Report now = reports.findById(reportId);
                assertThat(now.getStatus()).isEqualTo(status);
                assertThat(now.getCreatedAt()).isEqualTo(original.getCreatedAt());
                assertThat(now.getUpdatedAt()).isAfter(previous.getUpdatedAt());
                proof.record(status + ": updatedAt " + previous.getUpdatedAt() + " -> " + now.getUpdatedAt()
                        + ", createdAt still " + now.getCreatedAt());
                previous = now;
            }
            proof.shotViewer("RESOLVED record in the database viewer", "reports/" + reportId);
            page.navigate("/");
            assertThat(publicCard(page)).containsText("Resolved");
            proof.shot("public card shows Resolved");
            proof.record("The public card shows the Resolved badge");
            proof.pass();
        }
    }

    /** TC-06: visitors who are not signed in cannot open the admin page or change a status. */
    @Test
    @Order(7)
    void tc06AdminPagesAreLocked() throws Exception {
        try (Evidence proof = Evidence.withBrowser(SECURITY + "TC-06 Admin pages are locked", "TC-06 (FR-05, NFR-07)",
                "Unauthenticated GET /admin/dashboard and POST /admin/updateStatus go to /admin/login with no write;"
                        + " a wrong password shows a generic error.", port)) {
            ReportStatus statusBefore = reports.findById(reportId).getStatus();
            Page page = proof.page();
            page.navigate("/admin/dashboard");
            assertThat(page).hasURL(Pattern.compile(".*/admin/login"));
            proof.shot("dashboard request sent to the login page");
            proof.record("GET /admin/dashboard without signing in -> " + page.url());

            String token = page.locator("input[name=_csrf]").first().getAttribute("value");
            APIResponse response = page.request().post("/admin/updateStatus", RequestOptions.create()
                    .setForm(FormData.create().set("_csrf", token).set("reportId", reportId).set("status", "IN_PROGRESS"))
                    .setMaxRedirects(0));
            assertThat(response.status()).isEqualTo(302);
            assertThat(response.headers().get("location")).endsWith("/admin/login");
            assertThat(reports.findById(reportId).getStatus()).isEqualTo(statusBefore);
            proof.saveRecord("database record after the refused POST.json", "reports/" + reportId);
            proof.record("POST /admin/updateStatus without signing in -> HTTP " + response.status() + " to "
                    + response.headers().get("location") + "; status in the database is still " + statusBefore);

            for (String[] login : new String[][] {{"qa.admin", "wrong-password"}, {"nobody", "any-password"}}) {
                logIn(page, login[0], login[1]);
                assertThat(page.getByText("Invalid username or password")).isVisible();
                assertThat(page).hasURL(Pattern.compile(".*/admin/login.*"));
                proof.shot("generic error for " + login[0]);
            }
            proof.record("Wrong password and unknown user both show \"Invalid username or password\"");
            proof.pass();
        }
    }

    /** Only an admin can delete a report; the document is gone afterwards. */
    @Test
    @Order(8)
    void adminDeletesAReport() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "Admin deletes a report", "FR-05 (admin actions)",
                "After the admin confirms, the document is removed from the database and the public page.", port)) {
            proof.saveRecord("1 database before.json", "reports/" + reportId);
            Page page = proof.page();
            logIn(page, "qa.admin", "first-password");
            Locator row = adminRow(page);
            page.onceDialog(Dialog::accept);
            row.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Delete")).click();
            assertThat(page.getByText("Report deleted")).isVisible();
            proof.shot("report deleted");
            String after = proof.saveRecord("2 database after.json", "reports/" + reportId);
            assertThat(after).startsWith("HTTP 404");
            page.navigate("/");
            assertThat(publicCard(page)).hasCount(0);
            proof.record("The database answers HTTP 404 for the deleted document; the public page no longer shows it");
            proof.pass();
        }
    }

    /** TC-14: a script is shown as text and never runs; a form without its CSRF token is refused. */
    @Test
    @Order(9)
    void tc14ScriptsAndForgedForms() throws Exception {
        try (Evidence proof = Evidence.withBrowser(SECURITY + "TC-14 Scripts and forged forms", "TC-14 (NFR-09, NFR-10)",
                "<script> text is HTML-escaped and not run; the privacy notice is visible; a POST without the CSRF"
                        + " token is rejected.", port)) {
            List<String> dialogs = new CopyOnWriteArrayList<>();
            Page page = proof.page();
            page.onDialog(dialog -> {
                dialogs.add(dialog.message());
                dialog.dismiss();
            });
            page.navigate("/reports/new");
            assertThat(page.getByText("Prototype System: Do not enter sensitive personal information.")).isVisible();
            proof.shot("privacy notice on the form");
            String script = "<script>alert(1)</script>";
            fillForm(page, script, "Plaridel St., Alang-Alang, Mandaue", "<img src=x onerror=alert(2)> test");
            submit(page);
            assertThat(page.locator(".card").first()).containsText(script);
            proof.shot("script shown as plain text");
            proof.saveRecord("database record (stored as plain text).json", "reports/" + find(script).getReportId());
            assertThat(dialogs).isEmpty();
            proof.record("The card shows the text " + script + " and no alert opened");

            int before = reportCount();
            page.navigate("/reports/new");
            fillForm(page, "No token", "Plaridel St., Alang-Alang, Mandaue", "Forged form");
            // The token travels in the form's address and in a hidden field; a forged form has neither.
            page.evaluate("const f = document.forms[0]; f.action = '/reports/new'; f.elements._csrf?.remove()");
            submit(page);
            assertThat(page.getByText("This form has expired")).isVisible();
            proof.shot("form without its token is refused");
            assertThat(reportCount()).isEqualTo(before);
            proof.record("POST without the CSRF token -> \"This form has expired\" page; reports stay at " + before);
            proof.pass();
        }
    }

    /** TC-16: a 1 MB JPEG is stored; PDF, EXE, GIF, a renamed PDF and a 6 MB photo are refused everywhere. */
    @Test
    @Order(10)
    void tc16PhotoRules() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-16 Photo rules (PDF refused)", "TC-16 (FR-12, NFR-09)",
                "(a) a valid 1 MB JPEG is stored and shown; (c) .pdf, .exe and 6 MB files are rejected with an inline"
                        + " error and 0 database or photo-storage writes. Only JPEG, PNG and WebP up to 5 MB are allowed.",
                port)) {
            byte[] pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\ntrailer << >>\n%%EOF\n"
                    .getBytes(StandardCharsets.US_ASCII);
            int before = reportCount();
            long uploadsBefore = uploads();
            Page page = proof.page();

            page.navigate("/reports/new");
            assertThat(page.locator("#photoFile")).hasAttribute("accept", Pattern.compile(".*image/jpeg.*"));
            proof.record("File picker accepts only: " + page.locator("#photoFile").getAttribute("accept"));
            fillForm(page, "PDF check", "Plaridel St., Alang-Alang, Mandaue", "Trying to attach a PDF");
            page.locator("#photoFile").setInputFiles(new FilePayload("report.pdf", "application/pdf", pdf));
            assertThat(page.locator("#photo-error")).containsText("JPEG, PNG or WebP");
            assertThat((int) page.locator("#photoFile").evaluate("e => e.files.length")).isZero();
            proof.shot("PDF chosen - error shown and file removed");
            proof.record("report.pdf in the browser: \"" + page.locator("#photo-error").innerText()
                    + "\" and the file was removed from the form");
            submit(page); // DEF-08: pressing Submit right after the refused PDF must not save the report
            assertThat(page).hasURL(Pattern.compile(".*/reports/new"));
            assertThat(page.locator("#photo-error")).containsText("JPEG, PNG or WebP");
            assertThat(reportCount()).isEqualTo(before);
            proof.shot("Submit right after the PDF - report blocked");
            proof.record("Submit pressed right after the refused PDF (DEF-08): stayed on the form with the error,"
                    + " no report saved");

            // The same files again with the page's script blocked, so only the server decides.
            page.route("**/js/report-form.js", Route::abort);
            FilePayload[] refused = {
                new FilePayload("report.pdf", "application/pdf", pdf),
                new FilePayload("photo.jpg", "image/jpeg", pdf),
                new FilePayload("setup.exe", "application/x-msdownload", "MZ\u0090\u0000".getBytes(StandardCharsets.ISO_8859_1)),
                new FilePayload("animation.gif", "image/gif", "GIF89a\u0001\u0000\u0001\u0000".getBytes(StandardCharsets.ISO_8859_1)),
                new FilePayload("large.jpg", "image/jpeg", Photos.of("image/jpeg", 6 * 1024 * 1024).getBytes())};
            String[] labels = {"PDF", "PDF renamed to .jpg", "EXE", "GIF", "6 MB JPEG"};
            for (int i = 0; i < refused.length; i++) {
                page.navigate("/reports/new");
                fillForm(page, "Refused " + labels[i], "Plaridel St., Alang-Alang, Mandaue", "Server check");
                page.locator("#photoFile").setInputFiles(refused[i]);
                submit(page);
                Locator error = page.locator("#photo-error");
                assertThat(error).not().isEmpty();
                proof.shot("server refuses the " + labels[i]);
                proof.record(labels[i] + " (" + refused[i].name + ") without the page script: server answered \""
                        + error.innerText() + "\"");
            }
            assertThat(reportCount()).isEqualTo(before);
            assertThat(uploads()).isEqualTo(uploadsBefore);
            proof.record("Reports in the database: " + before + " before and after; photo uploads: 0");

            page.unroute("**/js/report-form.js");
            page.navigate("/reports/new");
            fillForm(page, "Photo check", "Plaridel St., Alang-Alang, Mandaue", "A valid 1 MB JPEG");
            page.locator("#photoFile").setInputFiles(
                    new FilePayload("photo.jpg", "image/jpeg", Photos.of("image/jpeg", 1024 * 1024).getBytes()));
            submit(page);
            assertThat(page.locator(".card").first().locator("img")).hasAttribute("src", Pattern.compile(".*/photo.png"));
            proof.shot("valid JPEG stored and shown");
            Report withPhoto = find("Photo check");
            proof.saveRecord("database record (valid photo).json", "reports/" + withPhoto.getReportId());
            proof.shotViewer("photo record in the database viewer", "reports/" + withPhoto.getReportId());
            assertThat(withPhoto.getImageUrl()).endsWith("/photo.png");
            assertThat(uploads()).isEqualTo(uploadsBefore + 1);
            proof.record("1 MB JPEG: uploaded once, imageUrl saved (" + withPhoto.getImageUrl() + ") and shown on the card");
            proof.pass();
        }
    }

    /** TC-17: same notice for any entry, only a hash is stored, and each link works once and for 30 minutes. */
    @Test
    @Order(11)
    void tc17PasswordReset() throws Exception {
        try (Evidence proof = Evidence.withBrowser(DATABASE + "TC-17 Password reset", "TC-17 (FR-13, NFR-06, NFR-07)",
                "(a) same notice for a valid and an unknown entry, hashed token saved only for the admin; (b) BCrypt"
                        + " passwordHash updated, new password works and old fails; (c) spent or expired links refused.",
                port)) {
            Admin admin = new Admin();
            admin.setUsername("reset.admin");
            admin.setEmail("reset.admin@example.com");
            admin.setPasswordHash(new BCryptPasswordEncoder().encode("old-password"));
            admins.save(admin);
            String id = admins.findByUsername("reset.admin").getAdminId();
            String oldHash = admins.findByUsername("reset.admin").getPasswordHash();
            proof.saveRecord("1 admin before.json", "admins/" + id);

            Page page = proof.page();
            for (String identifier : new String[] {"stranger", "reset.admin@example.com"}) {
                page.navigate("/admin/forgot-password");
                page.getByLabel("Username or Admin Official Email").fill(identifier);
                page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send Reset Link")).click();
                assertThat(page.getByRole(AriaRole.STATUS)).hasText(
                        "If an admin account matches your entry, a password reset link has been sent.");
                proof.shot("notice for " + identifier);
            }
            ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
            verify(mailSender, timeout(5000).times(1)).send(mail.capture());
            String rawToken = mail.getValue().getText().split("token=")[1].split("\\s")[0];
            proof.save("email that was sent.txt", "To: " + String.join(", ", mail.getValue().getTo()) + "\nSubject: "
                    + mail.getValue().getSubject() + "\n\n" + mail.getValue().getText());
            String record = proof.saveRecord("2 admin after the request.json", "admins/" + id);
            proof.shotViewer("hashed token in the database viewer", "admins/" + id);
            assertThat(mail.getValue().getTo()).containsExactly("reset.admin@example.com");
            assertThat(admins.findByUsername("reset.admin").getResetTokenHash()).isEqualTo(sha256(rawToken));
            assertThat(record).doesNotContain(rawToken);
            assertThat(admins.findByUsername("qa.admin").getResetTokenHash()).isNull();
            proof.record("Same notice for \"stranger\" and the real admin; exactly 1 email sent, to reset.admin@example.com");
            proof.record("Database keeps only the SHA-256 hash of the link's token; the token itself is nowhere in it");

            String link = "/admin/reset-password?token=" + rawToken;
            page.navigate(link);
            page.locator("#newPassword").fill("brand-new-password");
            page.locator("#confirmPassword").fill("brand-new-password");
            proof.shot("new password form");
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Reset Password")).click();
            assertThat(page.getByText("Your password was changed")).isVisible();
            proof.saveRecord("3 admin after the reset.json", "admins/" + id);
            proof.shotViewer("new BCrypt hash in the database viewer", "admins/" + id);
            Admin changed = admins.findByUsername("reset.admin");
            assertThat(changed.getPasswordHash()).startsWith("$2").isNotEqualTo(oldHash);
            assertThat(changed.getResetTokenHash()).isNull();
            proof.record("passwordHash changed to a new BCrypt hash ($2...); the token was cleared");

            logIn(page, "reset.admin", "brand-new-password");
            assertThat(page).hasURL(Pattern.compile(".*/admin/dashboard"));
            proof.shot("new password works");
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Logout")).click();
            logIn(page, "reset.admin", "old-password");
            assertThat(page.getByText("Invalid username or password")).isVisible();
            proof.shot("old password is refused");
            proof.record("Sign-in works with the new password and fails with the old one");

            page.navigate(link);
            assertThat(page.getByText("invalid, has expired or was already used")).isVisible();
            proof.shot("spent link is refused");
            page.navigate("/admin/forgot-password");
            page.getByLabel("Username or Admin Official Email").fill("reset.admin");
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send Reset Link")).click();
            verify(mailSender, timeout(5000).times(2)).send(mail.capture());
            String secondToken = mail.getValue().getText().split("token=")[1].split("\\s")[0];
            admins.saveResetToken(id, sha256(secondToken), FirestoreTypes.now().minusMinutes(31));
            proof.saveRecord("4 admin with a token older than 30 minutes.json", "admins/" + id);
            page.navigate("/admin/reset-password?token=" + secondToken);
            assertThat(page.getByText("invalid, has expired or was already used")).isVisible();
            proof.shot("expired link is refused");
            proof.record("A used link and a link older than 30 minutes both show the invalid or expired message");
            proof.pass();
        }
    }
}
