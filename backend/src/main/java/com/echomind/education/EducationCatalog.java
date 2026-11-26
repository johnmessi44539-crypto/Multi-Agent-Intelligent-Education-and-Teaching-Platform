package com.echomind.education;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class EducationCatalog {

    private final List<Course> courses;
    private final Map<String, Lesson> lessons;

    public EducationCatalog(ObjectMapper objectMapper) throws IOException {
        try (InputStream resource = new ClassPathResource("education/courses.json").getInputStream()) {
            courses = List.copyOf(objectMapper.readValue(resource, new TypeReference<List<Course>>() {}));
        }
        lessons = courses.stream().flatMap(course -> course.lessons().stream())
                .collect(Collectors.toUnmodifiableMap(Lesson::id, Function.identity()));
    }

    public List<CourseSummary> courseSummaries() {
        return courses.stream().map(course -> new CourseSummary(course.id(), course.title(), course.description(),
                course.category(), course.lessons().stream()
                        .map(lesson -> new LessonSummary(lesson.id(), lesson.title(), lesson.summary())).toList())).toList();
    }

    public Lesson requireLesson(String lessonId) {
        Lesson lesson = findLesson(lessonId);
        if (lesson == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到该课时");
        }
        return lesson;
    }

    Lesson findLesson(String lessonId) {
        return lessons.get(lessonId);
    }

    public record CourseSummary(String id, String title, String description, String category, List<LessonSummary> lessons) {}

    public record LessonSummary(String id, String title, String summary) {}

    private record Course(String id, String title, String description, String category, List<Lesson> lessons) {}

    public record Lesson(String id, String title, String summary, String content, List<Question> questions,
                         List<Flashcard> flashcards) {

        public LessonView toView() {
            return new LessonView(id, title, summary, content, questions.stream()
                    .map(question -> new QuestionView(question.id(), question.prompt(), question.options())).toList(), flashcards);
        }
    }

    public record LessonView(String id, String title, String summary, String content, List<QuestionView> questions,
                             List<Flashcard> flashcards) {}

    public record Question(String id, String prompt, List<Option> options, String correctOptionId, String explanation,
                           ReviewTopic review) {}

    public record ReviewTopic(String topic, List<String> facts, List<String> distractors) {}

    public record QuestionView(String id, String prompt, List<Option> options) {}

    public record Option(String id, String text) {}

    public record Flashcard(String id, String front, String back) {}
}
