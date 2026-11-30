package com.paayo.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit-level checks for the report data rules used by TC-01, TC-02 and TC-03.
 * Controller/Firestore behavior is tracked separately because this branch has no report controller/service.
 */
@Tag("tc-01-03-05")
class ReportTest {
    private Report validReport() {
        Report report = new Report();
        report.setTitle("Road repair");
        report.setCategory(Category.ROADWORKS);
        report.setLocation("Basak, Mandaue City");
        report.setDescription("Road surface is damaged near the intersection.");
        return report;
    }

    @Test
    void tc01_validReportWithoutPhotoPassesDomainValidation() {
        Report report = validReport();
        report.setImageUrl(null);
        assertThat(report.isValid()).isTrue();
        assertThat(report.getImageUrl()).isNull();
    }

    @Test
    void tc02_missingRequiredFieldsAreRejectedByDomainValidation() {
        for (String field : new String[] {"title", "location", "description", "category"}) {
            Report report = validReport();
            switch (field) {
                case "title" -> report.setTitle("");
                case "location" -> report.setLocation("  ");
                case "description" -> report.setDescription(null);
                case "category" -> report.setCategory(null);
                default -> throw new IllegalStateException(field);
            }
            assertThat(report.isValid()).as("field %s", field).isFalse();
        }
    }

    @Test
    void tc03_whitespaceOnlyAndOverLimitFieldsAreRejected() {
        Report whitespace = validReport();
        whitespace.setTitle("   \t");
        assertThat(whitespace.isValid()).isFalse();

        Report titleTooLong = validReport();
        titleTooLong.setTitle("T".repeat(101));
        assertThat(titleTooLong.isValid()).isFalse();

        Report locationTooLong = validReport();
        locationTooLong.setLocation("L".repeat(201));
        assertThat(locationTooLong.isValid()).isFalse();

        Report descriptionTooLong = validReport();
        descriptionTooLong.setDescription("D".repeat(1001));
        assertThat(descriptionTooLong.isValid()).isFalse();
    }

    @Test
    void reportStatusChangeUpdatesUpdatedAtWithoutChangingCreatedAt() {
        Report report = validReport();
        LocalDateTime created = LocalDateTime.of(2026, 11, 1, 10, 0);
        report.setCreatedAt(created);
        report.setStatus(ReportStatus.REPORTED);
        report.updateStatus(ReportStatus.IN_PROGRESS);
        assertThat(report.getStatus()).isEqualTo(ReportStatus.IN_PROGRESS);
        assertThat(report.getCreatedAt()).isEqualTo(created);
        assertThat(report.getUpdatedAt()).isNotNull();
    }
}
