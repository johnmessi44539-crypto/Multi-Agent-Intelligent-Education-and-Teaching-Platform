package com.echomind.education;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EducationLearningTest {

    @TempDir
    Path dataDir;

    private final ObjectMapper objectMapper = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final UUID workspace = UUID.randomUUID();
    private EducationCatalog catalog;
    private EducationPracticeService practice;

    @BeforeEach
    void setup() throws IOException {
        catalog = new EducationCatalog(objectMapper);
        practice = new EducationPracticeService(catalog, objectMapper, dataDir.toString());
    }

    @Test
    void catalogPublishesQuestionsWithoutTheGradingKey() {
        assertThat(catalog.courseSummaries()).hasSize(2);
        catalog.courseSummaries().forEach(course -> {
            assertThat(course.lessons()).hasSize(3);
            course.lessons().forEach(summary -> {
                EducationCatalog.Lesson lesson = catalog.requireLesson(summary.id());
                assertThat(lesson.flashcards()).hasSize(3);
                assertThat(lesson.questions()).hasSize(3).allSatisfy(question ->
                        assertThat(question.options()).extracting(EducationCatalog.Option::id)
                                .contains(question.correctOptionId()));
                assertThat(objectMapper.valueToTree(lesson.toView()).path("questions").get(0).properties())
                        .extracting(Map.Entry::getKey).containsExactlyInAnyOrder("id", "prompt", "options");
            });
        });
    }

    @Test
    void gradesAndPersistsAttemptsForOnlyTheSubmittingWorkspace() throws IOException {
        var first = practice.submit(workspace, "search-strategy", Map.of("search-1", "a", "search-2", "c", "search-3", "c"));
        var second = practice.submit(workspace, "search-strategy", Map.of("search-1", "a", "search-2", "b", "search-3", "c"));

        assertThat(first.correct()).isEqualTo(2);
        assertThat(first.items().get(1).correctOptionText()).isEqualTo("加入校名或校区名");
        assertThat(first.items().get(1).explanation()).isNotBlank();
        assertThat(first.items().get(1).correct()).isFalse();

        var reopened = new EducationPracticeService(catalog, objectMapper, dataDir.toString());
        var progress = reopened.progress(workspace);
        assertThat(progress.completedLessons()).containsExactly("search-strategy");
        assertThat(progress.totalAttempts()).isEqualTo(2);
        assertThat(progress.attempts()).containsExactly(second, first);
        assertThat(reopened.progress(UUID.randomUUID()).attempts()).isEmpty();
    }

    @Test
    void invalidSubmissionsLeaveProgressUnchanged() throws IOException {
        assertThatThrownBy(() -> practice.submit(workspace, "search-strategy", Map.of("search-1", "a")))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> practice.submit(workspace, "search-strategy", Map.of("search-1", "a", "search-2", "z", "search-3", "c")))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(practice.progress(workspace).totalAttempts()).isZero();
    }
}
