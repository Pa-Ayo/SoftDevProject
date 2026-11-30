# TC-13 test bundle — aligned to the uploaded `main` branch

## Branch inspection findings

The supplied repository snapshot contains these production classes:
- `com.paayo.service.NewsService`
- `com.paayo.newsbot.NewsScraper`
- `com.paayo.newsbot.TextParaphraser`
- `com.paayo.service.ImageStorageService`

It does **not** contain `com.paayo.service.ReportService`. The proposal's TC-13 list (PDF pp. 37–38) names `ReportService`, `NewsService`, `NewsScraper`, and `TextParaphraser`. The branch instead has `ImageStorageService` for report-photo validation/storage and no report service/repository submission layer. The old `ReportServiceTest.java.template` therefore remains an inactive template and cannot be made into a real test without inventing production APIs.

The repository's existing JaCoCo plugin already binds `prepare-agent`, `report`, and `check` to `mvn test` and includes the proposal's four class names. The absent `ReportService` means the proposal's full four-class requirement is not currently verifiable against this branch. Do not report TC-13 as passed until the missing production class is implemented or the project team formally revises the requirement and coverage gate.

## Tests activated and adapted

The following starter templates were converted to compilable JUnit 5 tests and adapted to the constructors and behavior in this branch:
- `src/test/java/com/paayo/service/NewsServiceTest.java` — publishes valid articles, defaults missing publication dates, skips invalid/duplicate articles, fetches article text when the summary is blank, handles empty summaries and persistence errors, and checks repository delegation
- `src/test/java/com/paayo/newsbot/NewsScraperTest.java` — parses fixtures, filters unrelated articles, handles missing dates/thumbnails and changed layouts, extracts article text, and skips unavailable sources
- `src/test/java/com/paayo/newsbot/TextParaphraserTest.java` — blank input, HTML cleanup, sentence preservation, max length, truncation, and abbreviations

The remaining `.java.template` files are intentionally left inactive because their APIs are not present or verified in this branch.

## Run

From the repository root:

```bash
mvn clean test
```

JaCoCo HTML report:

```text
target/site/jacoco/index.html
```

The repository's current JaCoCo check remains authoritative for the three existing gated production classes among the proposal's list. The missing `ReportService` is an explicit TC-13 blocker.

## Execution status

This bundle was assembled from the uploaded repository ZIP. Maven was not available in the build environment used to prepare it, so the tests have **not** been compiled or executed here. Run `mvn clean test` locally and use the actual Surefire and JaCoCo reports as evidence; do not assume the build passes merely because the test sources are present.
