# Pa-Ayo automated test suite — proposal TC-01 to TC-17

This suite is based on the Test Case Matrix in `Team4_SoftwareProjectProposal.pdf` and the uploaded `SoftDevProject` main-branch ZIP. It deliberately distinguishes executable checks from scenarios that cannot yet run because the current branch does not contain the corresponding application layer.

## Run commands

### Unit tests and TC-13 JaCoCo gate

```bash
mvn clean test
```

This runs Surefire/JUnit tests and JaCoCo. The JaCoCo check is bound to `test`, matching the proposal's TC-13 command. HTML coverage is written to `target/site/jacoco/index.html`.

### Integration tests

Start the Firestore emulator configured by `firebase.json` / `src/test/resources/application-test.properties`, then run:

```bash
mvn clean verify -Pintegration
```

The `integration` profile activates Failsafe (`*IT`) tests. The Firestore emulator must be available at the host/port configured in the test profile. Live deployment checks need a URL:

```bash
mvn verify -Pintegration -Dit.test=RenderSmokeIT -Dsmoke.url=https://YOUR-RENDER-HOST
```

Install Playwright Chromium once if browser tests are enabled:

```bash
mvn exec:java -e -Dexec.classpathScope=test -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
```

Do not run destructive tests against production Firebase or Cloudinary credentials. Use emulator/test credentials.

## Traceability status

| Proposal test | Automated artifact / current coverage | Status in this branch |
|---|---|---|
| TC-01 | `ReportTest.tc01_validReportWithoutPhotoPassesDomainValidation` | Partial: model validation only; no report controller/service or Firestore save path exists in source |
| TC-02 | `ReportTest.tc02_missingRequiredFieldsAreRejectedByDomainValidation` | Partial: domain validation only; inline errors and zero Firestore writes need report controller |
| TC-03 | `ReportTest.tc03_whitespaceOnlyAndOverLimitFieldsAreRejected` | Partial: domain validation only; server response/no-write assertion needs report controller |
| TC-04 | `ProposalTraceabilityTest.tc04_reportCategoriesExposeTheThreeProposalFilterChoices` | Partial: category contract tested; HTTP filter and invalid-category fallback disabled because dashboard/report controller is absent |
| TC-05 | `ReportTest.reportStatusChangeUpdatesUpdatedAtWithoutChangingCreatedAt` | Partial: model transition tested; authenticated admin HTTP workflow is disabled because admin/report controllers and ReportService are absent |
| TC-06 | `ProposalTraceabilityTest.tc06_passwordEncoderStoresAHashRatherThanTheRawPassword` | Partial: BCrypt behavior tested; route redirect/session/no-write test disabled because admin controller is absent |
| TC-07 | `NewsServiceTest.publishesValidItemsAndDefaultsMissingDates` | Unit-tested with mocked repository and scraper; fixture-based news tests available |
| TC-08 | `NewsServiceTest.skipsNullBlankInvalidAndDuplicateArticles` | Unit-tested: duplicate URL is skipped and not saved |
| TC-09 | `NewsScraperTest.handlesMissingDateAndThumbnailWithoutThrowing` and added fixture/HTML cases | Unit-tested: absent date/image and changed/empty layout |
| TC-10 | `NewsScraperTest.scrapeSkipsUnavailableSourcesAndReturnsEmptyList`, `articleTextReturnsEmptyWhenTheArticleEndpointIsUnavailable`, `scrapeContinuesAfterAnEmptyOrChangedSource` | Unit-tested with local HTTP fixtures; does not wait 10 seconds against a real third-party host |
| TC-11 | `TextParaphraserTest` | Unit-tested for null/blank, short text, long text, sentence boundaries and max length |
| TC-12 | `ProposalTraceabilityTest.tc12_dashboardTemplateContainsReportCardsAndCategoryFilterBindings` | Partial: template bindings and placeholder are checked; 30-record Firestore seeding and responsive 4-column browser layout need a working dashboard controller/data source |
| TC-13 | JaCoCo `coverage` execution in `pom.xml` | Coverage gate configured for the four proposal classes at 80%; **`com.paayo.service.ReportService` is absent from this branch**, so that part of TC-13 cannot be genuinely covered until the class is implemented. Current `NewsScraper` coverage must be confirmed locally after running the added tests. |
| TC-14 | `ProposalTraceabilityTest.tc14_adminPasswordTemplatesUseEscapedThymeleafOutputAndCsrfFields` | Partial: Thymeleaf escaped-output and CSRF template contract checked; live XSS/CSRF POST test disabled pending controller routes |
| TC-15 | `RenderSmokeIT` | Live smoke test requires `-Dsmoke.url`; report submission/admin update are not performed against a live production site |
| TC-16 | `ImageStorageServiceTest` | Unit-tested: absent photo, valid JPEG signature, disallowed MIME, fake image content and >5 MB size. Actual Cloudinary upload and card rendering require integration/UI environment |
| TC-17 | `AdminAuthServiceTest` | Unit-tested: unknown user no token, token hash lookup, password rules, valid/expired token. Full generic HTTP response parity and real email delivery require admin controller/mail test environment |

## Known implementation gaps discovered in the uploaded main branch

The uploaded branch has `Report`, `ReportRepository`, `ImageStorageService`, `AdminAuthService`, `SecurityConfig`, `NewsService`, `NewsScraper`, and `TextParaphraser`. It does **not** have any `com.paayo.controller` classes or `com.paayo.service.ReportService`.

As a result, some proposal scenarios describe workflows (report submission, dashboard filtering, admin status updates, login/reset pages, HTTP security) whose request-handling code is not present in this branch. Tests for those workflows are explicitly disabled with reasons instead of being written to pass without exercising the behavior. Implement the missing controllers/service, then enable the corresponding disabled tests and add repository/emulator/Playwright assertions.

## Interpreting results

- A passing JUnit test means only the assertion in that test passed; it does not imply the entire proposal test case passed if the row is marked Partial.
- Disabled tests are visible in Surefire as skipped and are not evidence of a passed scenario.
- TC-13 passes only when all required classes exist, the JUnit run has zero failures, and JaCoCo reports at least 80% line coverage for each required class.
- TC-15 is environment-dependent and must not be reported as passed unless the deployed URL is supplied and the browser assertions complete.
