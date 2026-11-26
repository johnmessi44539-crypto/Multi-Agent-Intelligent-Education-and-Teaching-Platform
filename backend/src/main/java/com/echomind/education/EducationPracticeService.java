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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

@Service
public class EducationPracticeService {

    private final EducationCatalog catalog;
    private final ObjectMapper objectMapper;
    private final Path root;

    public EducationPracticeService(EducationCatalog catalog, ObjectMapper objectMapper, @Value("${echomind.storage.data-dir:data}") String dataDirectory) {
        this.catalog = catalog;
        this.objectMapper = objectMapper;
        this.root = Path.of(dataDirectory, "education", "practice");
    }

    public Attempt submit(UUID workspaceId, String lessonId, Map<String, String> answers) throws IOException {
        EducationCatalog.Lesson lesson = catalog.requireLesson(lessonId);
        if (answers.size() != lesson.questions().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请为当前课时的每一道题选择一个答案");
        }

        List<Feedback> items = lesson.questions().stream()
                .map(question -> grade(question, answers.get(question.id()))).toList();
        int correct = (int) items.stream().filter(Feedback::correct).count();
        Attempt attempt = new Attempt(UUID.randomUUID(), lessonId, Instant.now().toString(), correct, items.size(), items);
        save(workspaceId, attempt);
        return attempt;
    }

    public Progress progress(UUID workspaceId) throws IOException {
        Path directory = root.resolve(workspaceId.toString());
        if (Files.notExists(directory)) {
            return new Progress(List.of(), 0, List.of());
        }

        List<Attempt> attempts = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".json")).toList()) {
                attempts.add(objectMapper.readValue(file.toFile(), Attempt.class));
            }
        }
        attempts.sort(Comparator.comparing((Attempt attempt) -> Instant.parse(attempt.submittedAt())).reversed()
                .thenComparing(Attempt::id));
        List<String> completedLessons = attempts.stream().map(Attempt::lessonId).distinct().toList();
        return new Progress(completedLessons, attempts.size(), List.copyOf(attempts));
    }

    private Feedback grade(EducationCatalog.Question question, String selected) {
        if (selected == null || question.options().stream().noneMatch(option -> option.id().equals(selected))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "答案包含无效的题目或选项");
        }
        String correctText = question.options().stream()
                .filter(option -> option.id().equals(question.correctOptionId()))
                .findFirst().orElseThrow().text();
        return new Feedback(question.id(), question.prompt(), selected, question.correctOptionId(), correctText,
                question.explanation(), selected.equals(question.correctOptionId()));
    }

    private void save(UUID workspaceId, Attempt attempt) throws IOException {
        Path directory = Files.createDirectories(root.resolve(workspaceId.toString()));
        Path file = directory.resolve(attempt.id() + ".json");
        Path temporary = Files.createTempFile(directory, "attempt-", ".tmp");
        try {
            objectMapper.writeValue(temporary.toFile(), attempt);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, file);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public record Attempt(UUID id, String lessonId, String submittedAt, int correct, int total, List<Feedback> items) {}

    public record Feedback(String questionId, String prompt, String selectedOptionId, String correctOptionId,
                           String correctOptionText, String explanation, boolean correct) {}

    public record Progress(List<String> completedLessons, int totalAttempts, List<Attempt> attempts) {}
}
