package com.paayo.newsbot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("tc-11")
class TextParaphraserTest {
    private TextParaphraser paraphraser;

    @BeforeEach
    void setUp() { paraphraser = new TextParaphraser(300); }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\n\t"})
    void blankInputReturnsEmpty(String input) {
        assertThat(paraphraser.paraphrase(input)).isEmpty();
    }

    @Test
    void preservesShortSentencesAndStripsHtml() {
        assertThat(paraphraser.paraphrase("<p>Road repairs begin Monday.</p>"))
                .isEqualTo("Road repairs begin Monday.");
    }

    @Test
    void keepsWholeSentencesWithinLimit() {
        String result = paraphraser.paraphrase(
                ("Road repairs begin Monday. Residents should use the alternate route. ").repeat(20));
        assertThat(result.length()).isLessThanOrEqualTo(300);
        assertThat(result).doesNotContain("<p>");
    }

    @Test
    void truncatesOneLongSentenceAtWordBoundary() {
        String result = paraphraser.paraphrase("construction ".repeat(100).trim());
        assertThat(result.length()).isLessThanOrEqualTo(300);
        assertThat(result).endsWith("...");
        assertThat(result).doesNotContain("constructio...");
    }

    @Test
    void handlesTextShorterThanThreeCharactersWhenTruncationNotNeeded() {
        assertThat(new TextParaphraser(10).paraphrase("Hi.")).isEqualTo("Hi.");
    }

    @Test
    void doesNotSplitCommonAbbreviations() {
        assertThat(paraphraser.paraphrase("Dr. Santos said road repairs begin today."))
                .contains("Dr. Santos");
    }
}
