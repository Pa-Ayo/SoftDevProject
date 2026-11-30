package com.paayo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.paayo.exception.PersistenceException;
import com.paayo.model.NewsItem;
import com.paayo.newsbot.NewsScraper;
import com.paayo.newsbot.TextParaphraser;
import com.paayo.repository.NewsRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@Tag("tc-07-08")
class NewsServiceTest {
    @Mock NewsRepository repository;
    @Mock NewsScraper scraper;
    private NewsService service;

    @BeforeEach
    void setup() {
        service = new NewsService(repository, scraper, new TextParaphraser(300));
        lenient().when(repository.existsBySourceUrl(anyString())).thenReturn(false);
        lenient().when(repository.save(any(NewsItem.class))).thenAnswer(i -> i.getArgument(0));
    }

    private NewsItem item(String title, String url, String summary, LocalDate date) {
        NewsItem item = new NewsItem();
        item.setTitle(title); item.setSourceUrl(url); item.setSummary(summary);
        item.setPublishedDate(date); item.setSourceName("Test Government");
        return item;
    }

    @Test
    void publishesValidItemsAndDefaultsMissingDates() {
        when(scraper.scrape()).thenReturn(List.of(
                item("Road repair", "https://gov.test/a", "Road works start Monday.", null),
                item("Drainage", "https://gov.test/b", "Drainage repairs begin Tuesday.", LocalDate.of(2026, 1, 1))));
        assertThat(service.fetchAndPublishNews()).isEqualTo(2);
        ArgumentCaptor<NewsItem> captor = ArgumentCaptor.forClass(NewsItem.class);
        verify(repository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(n -> {
            assertThat(n.getPublishedDate()).isNotNull();
            assertThat(n.getFetchedAt()).isNotNull();
            assertThat(n.getSummary()).isNotBlank();
        });
    }

    @Test
    void skipsNullBlankInvalidAndDuplicateArticles() {
        NewsItem missingTitle = item(" ", "https://gov.test/a", "summary", LocalDate.now());
        NewsItem missingUrl = item("Road", " ", "summary", LocalDate.now());
        NewsItem duplicate = item("Road", "https://gov.test/dup", "summary", LocalDate.now());
        when(repository.existsBySourceUrl("https://gov.test/dup")).thenReturn(true);
        when(scraper.scrape()).thenReturn(List.of(missingTitle, missingUrl, duplicate));
        assertThat(service.fetchAndPublishNews()).isZero();
        verify(repository, never()).save(any());
    }

    @Test
    void fetchesArticleTextWhenSummaryIsBlankAndSkipsEmptyParaphrase() {
        NewsItem noSummary = item("Road", "https://gov.test/a", "", LocalDate.now());
        when(scraper.scrape()).thenReturn(List.of(noSummary));
        when(scraper.fetchArticleText("https://gov.test/a")).thenReturn("   ");
        assertThat(service.fetchAndPublishNews()).isZero();
        verify(repository, never()).save(any());
    }

    @Test
    void catchesPersistenceFailureAndContinues() {
        NewsItem n = item("Road", "https://gov.test/a", "Road repairs start Monday.", LocalDate.now());
        when(scraper.scrape()).thenReturn(List.of(n));
        when(repository.save(any(NewsItem.class))).thenThrow(new PersistenceException("db down", new RuntimeException("offline")));
        assertThat(service.fetchAndPublishNews()).isZero();
    }

    @Test
    void delegatesLatestAndDuplicateQueries() {
        when(repository.findLatest(5)).thenReturn(List.of());
        assertThat(service.getLatestNews(5)).isEmpty();
        when(repository.existsBySourceUrl("url")).thenReturn(true);
        assertThat(service.isDuplicate("url")).isTrue();
    }

    @Test
    void ignoresNullScrapeResultsListNotSupportedByContract() {
        when(scraper.scrape()).thenReturn(List.of());
        assertThat(service.fetchAndPublishNews()).isZero();
    }
}
