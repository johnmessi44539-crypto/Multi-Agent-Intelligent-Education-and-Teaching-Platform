package com.echomind.education;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/education")
@Tag(name = "EchoMind Education", description = "课程、课时练习和学习进度")
public class EducationLearningController {

    private final EducationCatalog catalog;
    private final EducationPracticeService practice;

    public EducationLearningController(EducationCatalog catalog, EducationPracticeService practice) {
        this.catalog = catalog;
        this.practice = practice;
    }

    @GetMapping("/courses")
    @Operation(summary = "查看课程目录")
    public List<EducationCatalog.CourseSummary> courses() {
        return catalog.courseSummaries();
    }

    @GetMapping("/lessons/{lessonId}")
    @Operation(summary = "查看课时讲义、练习题和复习卡")
    public EducationCatalog.LessonView lesson(@PathVariable String lessonId) {
        return catalog.requireLesson(lessonId).toView();
    }

    @PostMapping("/workspaces/{workspaceId}/practice")
    @Operation(summary = "提交课时练习并保存判分结果")
    public EducationPracticeService.Attempt submit(@PathVariable UUID workspaceId,
                                                   @RequestBody @Valid PracticeRequest request) throws IOException {
        return practice.submit(workspaceId, request.lessonId(), request.answers());
    }

    @GetMapping("/workspaces/{workspaceId}/progress")
    @Operation(summary = "查看已完成课时和练习记录")
    public EducationPracticeService.Progress progress(@PathVariable UUID workspaceId) throws IOException {
        return practice.progress(workspaceId);
    }

    public record PracticeRequest(@NotBlank @Size(max = 100) String lessonId,
                                  @NotEmpty @Size(max = 30) Map<@NotBlank @Size(max = 100) String,
                                          @NotBlank @Size(max = 100) String> answers) {}
}
