package com.echomind.education;

import org.springframework.beans.factory.annotation.Value;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

@Service
class GeneratedQuizService {
    private final EducationMaterials materials;
    private final StudyEngineClient engine;
    private final MistakeReviewHistory mistakeHistory;
    private final ObjectMapper json;
    private final Path root;

    GeneratedQuizService(EducationMaterials materials, StudyEngineClient engine, MistakeReviewHistory mistakeHistory,
                         ObjectMapper json, @Value("${echomind.storage.data-dir:data}") String dataDirectory) {
        this.materials = materials;
        this.engine = engine;
        this.mistakeHistory = mistakeHistory;
        this.json = json;
        this.root = Path.of(dataDirectory, "education", "generated-quizzes");
    }

    StudyEngineClient.Capabilities capabilities() {
        return engine.capabilities();
    }

    QuizView generate(UUID workspace, String query, int count, UUID materialId, String mode) throws IOException {
        List<EducationMaterials.Material> sources = materials.read(workspace).stream()
                .filter(material -> materialId == null || materialId.equals(material.id())).toList();
        if (sources.isEmpty()) {
            throw materialId == null
                    ? new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请先在学习资料中保存文字资料")
                    : new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到所选资料");
        }

        StudyEngineClient.Result result = engine.generate(query, count, sources, mode);
        verifyResult(result, sources, count);
        return saveQuiz(workspace, query, mode, result, null);
    }

    QuizView generateFromMistakes(UUID workspace, String query, int count, String period) throws IOException {
        if (count < 1 || count > 3) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "一份错题复习练习可以生成 1–3 道题");
        }
        List<MistakeReviewHistory.Candidate> candidates = mistakeHistory.collect(workspace, period, ZonedDateTime.now());
        if (candidates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "所选时段没有需要复习的课后错题。可以切换时段，或先完成一次课后练习。");
        }

        StudyEngineClient.Result result = engine.generateFromMistakes(query, count, candidates);
        MistakeReviewHistory.Candidate selected = candidates.stream()
                .filter(candidate -> candidate.source().id().equals(result.focusSourceId()))
                .findFirst().orElseThrow(GeneratedQuizService::invalidResult);
        verifyResult(result, List.of(selected.source()), count);
        String title = query.isBlank() ? selected.focus().topic() : query;
        return saveQuiz(workspace, title, "mistakes", result, selected.focus());
    }

    private QuizView saveQuiz(UUID workspace, String query, String mode, StudyEngineClient.Result result,
                              MistakeReviewHistory.Focus reviewFocus) throws IOException {
        verifyMode(result, mode);
        Quiz quiz = new Quiz(UUID.randomUUID(), query, Instant.now().toString(), result.questions(), result.steps(),
                mode, result.modelCalls(), reviewFocus);
        write(quizFile(workspace, quiz.id()), quiz);
        return view(quiz);
    }

    List<Summary> list(UUID workspace) throws IOException {
        List<Quiz> quizzes = readRecords(workspaceDirectory(workspace), Quiz.class);
        quizzes.sort(Comparator.comparing((Quiz quiz) -> Instant.parse(quiz.createdAt())).reversed().thenComparing(Quiz::id));
        List<Summary> result = new ArrayList<>();
        for (Quiz quiz : quizzes) {
            List<Path> attempts = recordFiles(attemptDirectory(workspace, quiz.id()));
            result.add(new Summary(quiz.id(), quiz.query(), quiz.createdAt(), quiz.questions().size(), attempts.size(), quiz.mode()));
        }
        return result;
    }

    QuizView get(UUID workspace, UUID quizId) throws IOException {
        return view(readQuiz(workspace, quizId));
    }

    Attempt submit(UUID workspace, UUID quizId, Map<String, String> answers) throws IOException {
        Quiz quiz = readQuiz(workspace, quizId);
        if (answers.size() != quiz.questions().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请完成测验中的每一道题");
        }

        List<Feedback> items = quiz.questions().stream().map(question -> grade(question, answers.get(question.id()))).toList();
        int correct = (int) items.stream().filter(Feedback::correct).count();
        Attempt attempt = new Attempt(UUID.randomUUID(), Instant.now().toString(), correct, items.size(), items);
        write(attemptDirectory(workspace, quizId).resolve(attempt.id() + ".json"), attempt);
        return attempt;
    }

    List<Attempt> attempts(UUID workspace, UUID quizId) throws IOException {
        readQuiz(workspace, quizId);
        List<Attempt> result = readRecords(attemptDirectory(workspace, quizId), Attempt.class);
        result.sort(Comparator.comparing((Attempt attempt) -> Instant.parse(attempt.submittedAt())).reversed().thenComparing(Attempt::id));
        return result;
    }

    private void verifyResult(StudyEngineClient.Result result, List<EducationMaterials.Material> sources, int count) {
        if (result.questions() == null || result.questions().size() != count || result.steps() == null || result.steps().isEmpty()
                || result.steps().stream().anyMatch(step -> step == null || blank(step.name()) || blank(step.detail()))) {
            throw invalidResult();
        }

        Map<UUID, EducationMaterials.Material> sourceById = new HashMap<>();
        sources.forEach(source -> sourceById.put(source.id(), source));
        Set<String> questionIds = new HashSet<>();
        for (Question question : result.questions()) {
            if (question == null || blank(question.id()) || !questionIds.add(question.id()) || blank(question.prompt())
                    || blank(question.explanation()) || question.options() == null || question.options().size() < 2
                    || question.options().size() > 4 || question.source() == null) {
                throw invalidResult();
            }
            Source citation = question.source();
            EducationMaterials.Material material = sourceById.get(citation.sourceId());
            if (material == null || !material.title().equals(citation.title()) || citation.passageIndex() < 1
                    || blank(citation.excerpt()) || !normalize(material.content()).contains(normalize(citation.excerpt()))) {
                throw invalidResult();
            }
            Set<String> optionIds = new HashSet<>();
            Set<String> optionTexts = new HashSet<>();
            for (EducationCatalog.Option option : question.options()) {
                if (option == null || blank(option.id()) || !optionIds.add(option.id()) || blank(option.text())
                        || !optionTexts.add(option.text().strip())) {
                    throw invalidResult();
                }
            }
            if (!optionIds.contains(question.correctOptionId())) {
                throw invalidResult();
            }
        }
    }

    private static ResponseStatusException invalidResult() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "出题结果未通过资料来源校验，请重试");
    }

    private void verifyMode(StudyEngineClient.Result result, String mode) {
        String returnedMode = result.mode() == null ? "rules" : result.mode();
        List<ModelCall> calls = result.modelCalls() == null ? List.of() : result.modelCalls();
        boolean valid = mode.equals(returnedMode) && switch (mode) {
            case "mistakes" -> result.focusSourceId() != null && "diagnose".equals(result.steps().getFirst().name())
                    && validReviewTrace(calls, true);
            case "reviewed" -> result.focusSourceId() == null && validReviewTrace(calls, false);
            default -> result.focusSourceId() == null && calls.isEmpty();
        };
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "学习引擎返回的出题模式或审查记录不完整");
        }
    }

    private boolean validReviewTrace(List<ModelCall> calls, boolean diagnosed) {
        if (calls.stream().anyMatch(call -> call == null || blank(call.stage()) || blank(call.model()) || call.latencyMs() < 0
                || (call.inputTokens() != null && call.inputTokens() < 0) || (call.outputTokens() != null && call.outputTokens() < 0))) {
            return false;
        }
        List<String> stages = calls.stream().map(ModelCall::stage).toList();
        if (diagnosed) {
            if (stages.isEmpty() || !"diagnose".equals(stages.getFirst())) {
                return false;
            }
            stages = stages.subList(1, stages.size());
        }
        return switch (stages.size()) {
            case 2 -> stages.equals(List.of("author", "review"));
            case 3 -> stages.equals(List.of("author", "revise", "review"));
            case 4 -> stages.equals(List.of("author", "review", "revise", "review"));
            default -> false;
        };
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String normalize(String text) {
        return text.replaceAll("(?U)\\s+", " ").strip();
    }

    private Feedback grade(Question question, String selected) {
        if (selected == null || question.options().stream().noneMatch(option -> option.id().equals(selected))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "答案包含无效的题目或选项");
        }
        String correctText = question.options().stream().filter(option -> option.id().equals(question.correctOptionId()))
                .findFirst().orElseThrow().text();
        return new Feedback(question.id(), question.prompt(), selected, question.correctOptionId(), correctText,
                question.explanation(), selected.equals(question.correctOptionId()), question.source());
    }

    private QuizView view(Quiz quiz) {
        return new QuizView(quiz.id(), quiz.query(), quiz.createdAt(), quiz.questions().stream()
                .map(question -> new EducationCatalog.QuestionView(question.id(), question.prompt(), question.options())).toList(),
                quiz.steps(), quiz.mode(), quiz.modelCalls(), quiz.reviewFocus());
    }

    private Quiz readQuiz(UUID workspace, UUID quizId) throws IOException {
        Path path = quizFile(workspace, quizId);
        if (Files.notExists(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该资料测验");
        }
        return json.readValue(path.toFile(), Quiz.class);
    }

    private Path workspaceDirectory(UUID workspace) {
        return root.resolve(workspace.toString());
    }

    private Path quizFile(UUID workspace, UUID quizId) {
        return workspaceDirectory(workspace).resolve(quizId + ".json");
    }

    private Path attemptDirectory(UUID workspace, UUID quizId) {
        return workspaceDirectory(workspace).resolve(quizId.toString());
    }

    private List<Path> recordFiles(Path directory) throws IOException {
        if (Files.notExists(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".json")).toList();
        }
    }

    private <T> List<T> readRecords(Path directory, Class<T> type) throws IOException {
        List<T> items = new ArrayList<>();
        for (Path path : recordFiles(directory)) {
            items.add(json.readValue(path.toFile(), type));
        }
        return items;
    }

    private void write(Path destination, Object record) throws IOException {
        Path directory = Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(directory, "record-", ".tmp");
        try {
            json.writeValue(temporary.toFile(), record);
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, destination);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    record Source(UUID sourceId, String title, String excerpt, int passageIndex) {}
    record Step(String name, String detail) {}
    record ModelCall(String stage, String model, int latencyMs, Integer inputTokens, Integer outputTokens) {}
    record Question(String id, String prompt, List<EducationCatalog.Option> options, String correctOptionId, String explanation, Source source) {}
    private record Quiz(UUID id, String query, String createdAt, List<Question> questions, List<Step> steps,
                        String mode, List<ModelCall> modelCalls, MistakeReviewHistory.Focus reviewFocus) {
        Quiz {
            mode = mode == null ? "rules" : mode;
            modelCalls = modelCalls == null ? List.of() : List.copyOf(modelCalls);
        }
    }
    record QuizView(UUID id, String query, String createdAt, List<EducationCatalog.QuestionView> questions, List<Step> steps,
                    String mode, List<ModelCall> modelCalls, MistakeReviewHistory.Focus reviewFocus) {}
    record Summary(UUID id, String query, String createdAt, int questionCount, int attemptCount, String mode) {}
    record Attempt(UUID id, String submittedAt, int correct, int total, List<Feedback> items) {}
    record Feedback(String questionId, String prompt, String selectedOptionId, String correctOptionId,
                    String correctOptionText, String explanation, boolean correct, Source source) {}
}
