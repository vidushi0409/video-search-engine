package com.videosearch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.videosearch.config.AppProperties;
import com.videosearch.dto.FrameMatch;
import com.videosearch.dto.FrameSearchFilter;
import com.videosearch.dto.SearchRequest;
import com.videosearch.dto.SearchResponse;
import com.videosearch.entity.QueryType;
import com.videosearch.entity.Role;
import com.videosearch.entity.SearchHistory;
import com.videosearch.exception.AiServiceException;
import com.videosearch.exception.BadRequestException;
import com.videosearch.exception.PayloadTooLargeException;
import com.videosearch.repository.FrameRepository;
import com.videosearch.repository.SearchHistoryRepository;
import com.videosearch.repository.UserRepository;
import com.videosearch.security.CurrentUser;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

/**
 * SearchService on its own: the AI service, the database and the history are Mockito mocks,
 * so each test decides exactly what they answer and checks what the service asked of them.
 * (SearchApiTest runs the same service against the real database.)
 */
@ExtendWith(MockitoExtension.class)
class SearchServiceTest {

    private static final double MIN_TEXT = 0.10;
    private static final double MIN_IMAGE = 0.60;
    private static final CurrentUser ASHA = new CurrentUser(2, "Asha", "asha@example.com", Role.USER);
    private static final CurrentUser ADMIN = new CurrentUser(4, "Admin", "admin@example.com", Role.ADMIN);

    @Mock private AiServiceClient ai;
    @Mock private ModelGuard modelGuard;
    @Mock private FrameRepository frames;
    @Mock private SearchHistoryRepository history;
    @Mock private UserRepository users;
    private SearchService service;
    private final float[] embedding = new float[768];

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties("../storage", "http://127.0.0.1:8000", "m", 60, 1L << 30,
                new AppProperties.Search(MIN_TEXT, MIN_IMAGE, 0.03, 3, 30), new AppProperties.Jwt("", 120, false));
        service = new SearchService(ai, modelGuard, frames, history, users, props);
    }

    private static SearchRequest text(String query) {
        return new SearchRequest(query, null, null, null, null, null);
    }

    /** One frame of video 12 at 15-16 s with the given score. */
    private void frameScoring(double score) {
        when(frames.search(any(), any(), anyInt()))
                .thenReturn(List.of(new FrameMatch(500, 12, "Garden", 15, 16, "thumbnails/12/000015.jpg", score)));
    }

    private SearchHistory savedHistory() {
        ArgumentCaptor<SearchHistory> saved = ArgumentCaptor.forClass(SearchHistory.class);
        verify(history).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void aTextQueryIsEmbeddedSearchedTurnedIntoClipsAndSaved() {
        when(ai.embedText("a red circle")).thenReturn(embedding);
        frameScoring(0.17);

        SearchResponse response = service.searchText(ASHA, text("  a red circle "));

        assertThat(response.noGoodMatch()).isFalse();
        assertThat(response.clips()).singleElement().satisfies(clip -> {
            assertThat(clip.videoId()).isEqualTo(12);
            assertThat(clip.startSec()).isEqualTo(15);
            assertThat(clip.score()).isEqualTo(0.17);
            assertThat(clip.thumbnailUrl()).isEqualTo("/api/frames/500/thumbnail");
        });
        SearchHistory saved = savedHistory();
        assertThat(saved.getQueryType()).isEqualTo(QueryType.TEXT);
        assertThat(saved.getQueryText()).isEqualTo("a red circle");       // stripped
        assertThat(saved.getResultCount()).isEqualTo(1);
    }

    @Test
    void textAndPhotoUseTheirOwnMinimumScore() {
        when(ai.embedText(any())).thenReturn(embedding);
        when(ai.embedImage(any())).thenReturn(embedding);
        frameScoring(0.30);                       // good for text (0.10), weak for a photo (0.60)

        assertThat(service.searchText(ASHA, text("a red circle")).noGoodMatch()).isFalse();
        SearchResponse photo = service.searchImage(ASHA, new MockMultipartFile("file", "car.jpg", "image/jpeg",
                new byte[] {1, 2, 3}), text(null));
        assertThat(photo.noGoodMatch()).isTrue();
        assertThat(photo.clips()).isEmpty();
    }

    @Test
    void aUserSearchesOnlyTheirOwnVideosAndAnAdminEveryones() {
        when(ai.embedText(any())).thenReturn(embedding);
        ArgumentCaptor<FrameSearchFilter> filter = ArgumentCaptor.forClass(FrameSearchFilter.class);

        service.searchText(ASHA, text("gate"));
        service.searchText(ADMIN, text("gate"));

        verify(frames, org.mockito.Mockito.times(2)).search(any(), filter.capture(), anyInt());
        assertThat(filter.getAllValues().get(0).ownerId()).isEqualTo(2L);
        assertThat(filter.getAllValues().get(1).ownerId()).isNull();
    }

    @Test
    void anEndDateIncludesThatWholeDay() {
        when(ai.embedText(any())).thenReturn(embedding);
        ArgumentCaptor<FrameSearchFilter> filter = ArgumentCaptor.forClass(FrameSearchFilter.class);

        service.searchText(ASHA, new SearchRequest("gate", List.of(12L), "night",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5), 5));

        verify(frames).search(any(), filter.capture(), anyInt());
        ZoneId zone = ZoneId.systemDefault();
        assertThat(filter.getValue().uploadedFrom()).isEqualTo(LocalDate.of(2026, 12, 1).atStartOfDay(zone).toInstant());
        assertThat(filter.getValue().uploadedBefore()).isEqualTo(LocalDate.of(2026, 12, 6).atStartOfDay(zone).toInstant());
        assertThat(filter.getValue().videoIds()).containsExactly(12L);
        assertThat(filter.getValue().tag()).isEqualTo("night");
    }

    @Test
    void badRequestsAreRefusedBeforeTheAiServiceIsAsked() {
        assertThatThrownBy(() -> service.searchText(ASHA, text("   "))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.searchText(ASHA, text("x".repeat(501)))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.searchText(ASHA, new SearchRequest("gate", null, null,
                LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 1), null)))
                .hasMessage("The start date is after the end date.");
        assertThatThrownBy(() -> service.searchText(ASHA, new SearchRequest("gate", null, null, null, null, 51)))
                .hasMessage("The number of results must be 1 to 50.");

        verifyNoInteractions(ai, modelGuard, frames, history);
    }

    @Test
    void anEmptyOrTooLargePhotoIsRefusedWithoutReadingIt() throws Exception {
        MultipartFile huge = mock(MultipartFile.class);
        when(huge.getSize()).thenReturn(AiServiceClient.MAX_PHOTO_BYTES + 1);

        assertThatThrownBy(() -> service.searchImage(ASHA, huge, text(null)))
                .isInstanceOf(PayloadTooLargeException.class);
        assertThatThrownBy(() -> service.searchImage(ASHA, new MockMultipartFile("file", new byte[0]), text(null)))
                .hasMessage("Choose a photo to search with.");

        verify(huge, never()).getBytes();
        verifyNoInteractions(ai, history);
    }

    @Test
    void theModelIsCheckedBeforeTheQueryIsEmbedded() {
        doThrow(new AiServiceException("The AI service makes embeddings with B/32, but the frames ..."))
                .when(modelGuard).check();

        assertThatThrownBy(() -> service.searchText(ASHA, text("gate"))).isInstanceOf(AiServiceException.class);

        verifyNoInteractions(ai, frames, history);
    }

    @Test
    void aFailedSearchIsNotSavedInTheHistory() {
        when(ai.embedText(any())).thenThrow(new AiServiceException("The AI service ... is not reachable."));

        assertThatThrownBy(() -> service.searchText(ASHA, text("gate"))).isInstanceOf(AiServiceException.class);

        verify(history, never()).save(any());
    }

    @Test
    void aPhotoSearchIsSavedUnderTheFileNameOnly() {
        when(ai.embedImage(new byte[] {7})).thenReturn(embedding);
        InOrder order = inOrder(modelGuard, ai, frames, history);

        service.searchImage(ASHA, new MockMultipartFile("file", "C:\\Users\\asha\\car.jpg", "image/jpeg",
                new byte[] {7}), text(null));

        order.verify(modelGuard).check();
        order.verify(ai).embedImage(new byte[] {7});
        order.verify(frames).search(any(), any(), anyInt());
        order.verify(history).save(any());
        SearchHistory saved = savedHistory();
        assertThat(saved.getQueryType()).isEqualTo(QueryType.IMAGE);
        assertThat(saved.getQueryText()).isEqualTo("car.jpg");
        assertThat(saved.getResultCount()).isZero();
    }
}
