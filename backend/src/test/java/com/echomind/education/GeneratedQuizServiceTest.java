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
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class GeneratedQuizServiceTest {
    @TempDir
    Path directory;

    private final ObjectMapper json = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    private final UUID workspace = UUID.randomUUID();
    private final UUID otherWorkspace = UUID.randomUUID();
    private final StudyEngineClient engine = mock(StudyEngineClient.class);
    private EducationMaterials materials;
    private EducationPracticeService practice;
    private MistakeReviewHistory mistakeHistory;
    private GeneratedQuizService quizzes;

    @BeforeEach
    void setup() throws IOException {
        materials = new EducationMaterials(directory.resolve("materials").toString(), json);
        var catalog = new EducationCatalog(json);
        practice = new EducationPracticeService(catalog, json, directory.toString());
        mistakeHistory = new MistakeReviewHistory(practice, catalog);
        quizzes = new GeneratedQuizService(materials, engine, mistakeHistory, json, directory.toString());
    }

    @Test
    void persistsQuizAndGradesWithoutPublishingAnswerKeyBeforeSubmission() throws IOException {
        var saved = materials.add(workspace, "校车笔记", "通知的生效日期是 9 月 12 日。\n请核对校区。");
        var selected = materials.read(workspace).getFirst();
        when(engine.generate("日期", 1, List.of(selected), "rules"))
                .thenReturn(result(new GeneratedQuizService.Source(saved.id(), saved.title(), "通知的生效日期是 9 月 12 日。", 1)));

        var quiz = quizzes.generate(workspace, "日期", 1, saved.id(), "rules");
        assertThat(json.valueToTree(quiz).path("questions").get(0).propertyStream().map(Map.Entry::getKey))
                .containsExactlyInAnyOrder("id", "prompt", "options");
        assertThat(quizzes.list(otherWorkspace)).isEmpty();
        assertThatThrownBy(() -> quizzes.get(otherWorkspace, quiz.id())).isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> quizzes.submit(workspace, quiz.id(), Map.of("question-1", "missing")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(quizzes.attempts(workspace, quiz.id())).isEmpty();
        var attempted = quizzes.submit(workspace, quiz.id(), Map.of("question-1", "b"));
        assertThat(attempted.correct()).isZero();
        assertThat(attempted.items().getFirst().correctOptionText()).isEqualTo("9 月 12 日");

        var reopened = new GeneratedQuizService(materials, engine, mistakeHistory, json, directory.toString());
        assertThat(reopened.get(workspace, quiz.id())).isEqualTo(quiz);
        assertThat(reopened.attempts(workspace, quiz.id())).containsExactly(attempted);
        assertThat(reopened.list(workspace).getFirst().attemptCount()).isEqualTo(1);
    }

    @Test
    void refusesForeignMaterialAndRejectsInventedEvidence() throws IOException {
        var foreign = materials.add(otherWorkspace, "外部资料", "其他工作区的内容。");
        assertThatThrownBy(() -> quizzes.generate(workspace, "日期", 1, foreign.id(), "rules")).isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(engine);

        var local = materials.add(workspace, "校车笔记", "出发時間是下午三点。");
        when(engine.generate(eq("日期"), eq(1), anyList(), eq("rules")))
                .thenReturn(result(new GeneratedQuizService.Source(local.id(), local.title(), "这段原文并不存在。", 1)));
        assertThatThrownBy(() -> quizzes.generate(workspace, "日期", 1, null, "rules")).isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertThat(quizzes.list(workspace)).isEmpty();
    }

    @Test
    void reviewedModeRequiresReviewAndPersistsProviderUsage() throws IOException {
        var saved = materials.add(workspace, "校车笔记", "通知的生效日期是 9 月 12 日。");
        var fixture = result(new GeneratedQuizService.Source(saved.id(), saved.title(), "通知的生效日期是 9 月 12 日。", 1));
        var author = new GeneratedQuizService.ModelCall("author", "test-model", 15, 301, 22);
        var review = new GeneratedQuizService.ModelCall("review", "test-model", 7, null, null);
        when(engine.generate(eq("日期"), eq(1), anyList(), eq("reviewed")))
                .thenReturn(new StudyEngineClient.Result(fixture.questions(), fixture.steps(), "reviewed", List.of(author), null))
                .thenReturn(new StudyEngineClient.Result(fixture.questions(), fixture.steps(), "reviewed", List.of(author, review), null));

        assertThatThrownBy(() -> quizzes.generate(workspace, "日期", 1, saved.id(), "reviewed"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertThat(quizzes.list(workspace)).isEmpty();

        var quiz = quizzes.generate(workspace, "日期", 1, saved.id(), "reviewed");
        assertThat(quiz.mode()).isEqualTo("reviewed");
        assertThat(quizzes.get(workspace, quiz.id()).modelCalls()).containsExactly(author, review);
        assertThat(quizzes.list(workspace).getFirst().mode()).isEqualTo("reviewed");
    }

    @Test
    void diagnosisRequiresASavedWrongAnswerAndKeepsTheConfirmedFocus() throws IOException {
        practice.submit(otherWorkspace, "java-control-flow", Map.of("flow-1", "b", "flow-2", "a", "flow-3", "a"));
        assertThatThrownBy(() -> quizzes.generateFromMistakes(workspace, "", 1, "recent"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
        verifyNoInteractions(engine);

        practice.submit(workspace, "java-types", Map.of("types-1", "a", "types-2", "c", "types-3", "b"));
        var latest = practice.submit(workspace, "java-types", Map.of("types-1", "a", "types-2", "c", "types-3", "a"));
        var candidates = mistakeHistory.collect(workspace, "recent", ZonedDateTime.now());
        assertThat(candidates).extracting(candidate -> candidate.focus().questionId()).containsExactly("types-1");
        var focus = candidates.getFirst();
        assertThat(focus.focus().timesMissed()).isEqualTo(2);
        assertThat(focus.focus().attemptId()).isEqualTo(latest.id());
        var source = focus.source();
        var fixture = result(new GeneratedQuizService.Source(source.id(), source.title(), source.content().lines().findFirst().orElseThrow(), 1));
        var steps = List.of(new GeneratedQuizService.Step("diagnose", "已选定知识点"), fixture.steps().getFirst());
        var calls = List.of(new GeneratedQuizService.ModelCall("diagnose", "test-model", 4, 49, 12),
                new GeneratedQuizService.ModelCall("author", "test-model", 15, 301, 22),
                new GeneratedQuizService.ModelCall("review", "test-model", 7, 170, 12));
        when(engine.generateFromMistakes("", 1, candidates))
                .thenReturn(new StudyEngineClient.Result(fixture.questions(), steps, "mistakes", calls, UUID.randomUUID()))
                .thenReturn(new StudyEngineClient.Result(fixture.questions(), steps, "mistakes", calls, source.id()));

        assertThatThrownBy(() -> quizzes.generateFromMistakes(workspace, "", 1, "recent"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertThat(quizzes.list(workspace)).isEmpty();
        var quiz = quizzes.generateFromMistakes(workspace, "", 1, "recent");
        assertThat(quiz.query()).isEqualTo("整数除法");
        assertThat(quizzes.get(workspace, quiz.id()).reviewFocus()).isEqualTo(focus.focus());
        assertThat(quizzes.get(workspace, quiz.id()).modelCalls()).isEqualTo(calls);
    }

    @Test
    void lastWeekUsesTheCalendarBoundaryAndOnlyMistakesLeftInTheLatestAttemptWithinThatPeriod() throws IOException {
        var wrong = practice.submit(workspace, "java-types", Map.of("types-1", "a", "types-2", "c", "types-3", "a"));
        var corrected = practice.submit(workspace, "java-types", Map.of("types-1", "b", "types-2", "c", "types-3", "a"));
        var latestLastWeek = at(wrong, "2026-11-22T23:59:59+08:00");
        var firstLastWeek = at(wrong, "2026-11-16T00:00:00+08:00");
        var beforeLastWeek = at(wrong, "2026-11-15T23:59:59+08:00");
        var firstThisWeek = at(corrected, "2026-11-23T00:00:00+08:00");
        var historyPractice = mock(EducationPracticeService.class);
        when(historyPractice.progress(workspace)).thenReturn(new EducationPracticeService.Progress(
                List.of("java-types"), 4, List.of(firstThisWeek, latestLastWeek, firstLastWeek, beforeLastWeek)));
        var history = new MistakeReviewHistory(historyPractice, new EducationCatalog(json));
        ZonedDateTime now = ZonedDateTime.parse("2026-11-26T12:00:00+08:00[Asia/Shanghai]");

        var lastWeek = history.collect(workspace, "last_week", now);
        assertThat(lastWeek).hasSize(1);
        assertThat(lastWeek.getFirst().focus().attemptId()).isEqualTo(latestLastWeek.id());
        assertThat(lastWeek.getFirst().focus().timesMissed()).isEqualTo(2);
        assertThat(history.collect(workspace, "recent", now)).isEmpty();
    }

    private static EducationPracticeService.Attempt at(EducationPracticeService.Attempt attempt, String timestamp) {
        return new EducationPracticeService.Attempt(UUID.randomUUID(), attempt.lessonId(), ZonedDateTime.parse(timestamp).toInstant().toString(),
                attempt.correct(), attempt.total(), attempt.items());
    }

    private StudyEngineClient.Result result(GeneratedQuizService.Source source) {
        var question = new GeneratedQuizService.Question("question-1", "通知的生效日期是____。",
                List.of(new EducationCatalog.Option("a", "9 月 12 日"), new EducationCatalog.Option("b", "9 月 13 日")),
                "a", "原文列出了生效日期。", source);
        return new StudyEngineClient.Result(List.of(question), List.of(new GeneratedQuizService.Step("retrieve", "已读取资料")), null, null, null);
    }
}
