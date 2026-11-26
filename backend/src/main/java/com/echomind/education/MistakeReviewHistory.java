package com.echomind.education;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
class MistakeReviewHistory {
    private final EducationPracticeService practice;
    private final EducationCatalog catalog;

    MistakeReviewHistory(EducationPracticeService practice, EducationCatalog catalog) {
        this.practice = practice;
        this.catalog = catalog;
    }

    List<Candidate> collect(UUID workspace, String period, ZonedDateTime now) throws IOException {
        ZonedDateTime end = "last_week".equals(period)
                ? now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(now.getZone())
                : now;
        Instant start = ("last_week".equals(period) ? end.minusWeeks(1) : end.minusDays(30)).toInstant();
        Instant until = end.toInstant();
        var byLesson = practice.progress(workspace).attempts().stream()
                .filter(attempt -> {
                    Instant submitted = Instant.parse(attempt.submittedAt());
                    return !submitted.isBefore(start) && submitted.isBefore(until);
                })
                .collect(Collectors.groupingBy(EducationPracticeService.Attempt::lessonId, LinkedHashMap::new, Collectors.toList()));

        List<Candidate> result = new ArrayList<>();
        for (var entry : byLesson.entrySet()) {
            EducationCatalog.Lesson lesson = catalog.findLesson(entry.getKey());
            if (lesson == null) {
                continue;
            }
            List<EducationPracticeService.Attempt> attempts = entry.getValue();
            EducationPracticeService.Attempt latest = attempts.getFirst();
            var missedCounts = attempts.stream().flatMap(attempt -> attempt.items().stream())
                    .filter(item -> !item.correct())
                    .collect(Collectors.groupingBy(EducationPracticeService.Feedback::questionId, Collectors.summingInt(item -> 1)));
            var questions = lesson.questions().stream().collect(Collectors.toMap(EducationCatalog.Question::id, question -> question));
            for (EducationPracticeService.Feedback item : latest.items()) {
                EducationCatalog.Question question = questions.get(item.questionId());
                if (item.correct() || question == null || question.review() == null
                        || !question.prompt().equals(item.prompt()) || !question.correctOptionId().equals(item.correctOptionId())) {
                    continue;
                }
                String selected = question.options().stream().filter(option -> option.id().equals(item.selectedOptionId()))
                        .map(EducationCatalog.Option::text).findFirst().orElse(null);
                if (selected != null) {
                    result.add(candidate(lesson, question, latest, selected, item.correctOptionText(), missedCounts.get(item.questionId())));
                }
            }
        }
        return List.copyOf(result);
    }

    private Candidate candidate(EducationCatalog.Lesson lesson, EducationCatalog.Question question,
                                EducationPracticeService.Attempt attempt, String selected, String correct, int timesMissed) {
        EducationCatalog.ReviewTopic review = question.review();
        UUID sourceId = UUID.nameUUIDFromBytes(("education-review:" + lesson.id() + ":" + question.id()).getBytes(StandardCharsets.UTF_8));
        var source = new EducationMaterials.Material(sourceId, lesson.title() + " · " + review.topic() + "复习资料",
                String.join("\n", review.facts()));
        var mistake = new Mistake(sourceId, review.topic(), question.prompt(), selected, correct, timesMissed, attempt.submittedAt(),
                review.distractors());
        var focus = new Focus(attempt.id(), lesson.id(), lesson.title(), question.id(), review.topic(), attempt.submittedAt(), timesMissed);
        return new Candidate(source, mistake, focus);
    }

    record Mistake(UUID sourceId, String topic, String question, String selectedAnswer, String correctAnswer,
                   int timesMissed, String submittedAt, List<String> distractors) {}

    record Focus(UUID attemptId, String lessonId, String lessonTitle, String questionId, String topic,
                 String submittedAt, int timesMissed) {}

    record Candidate(EducationMaterials.Material source, Mistake mistake, Focus focus) {}
}
