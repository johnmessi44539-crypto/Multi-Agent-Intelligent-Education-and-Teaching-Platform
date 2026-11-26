package com.echomind.education;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/education/workspaces/{workspaceId}/generated-quizzes")
@Tag(name = "EchoMind Study Engine", description = "按工作区资料生成测验、判分与查看历史")
public class GeneratedQuizController {
    private final GeneratedQuizService quizzes;

    public GeneratedQuizController(GeneratedQuizService quizzes) {
        this.quizzes = quizzes;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public GeneratedQuizService.QuizView generate(@PathVariable UUID workspaceId,
                                                  @Valid @RequestBody GenerateRequest request) throws IOException {
        String query = request.query() == null ? "" : request.query().strip();
        String mode = request.mode() == null ? "rules" : request.mode();
        if ("mistakes".equals(mode)) {
            if (request.materialId() != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "错题复习已关联课内资料，请清除手动资料选择");
            }
            return quizzes.generateFromMistakes(workspaceId, query, request.count(), request.reviewPeriod());
        }
        return quizzes.generate(workspaceId, query, request.count(), request.materialId(), mode);
    }

    @GetMapping("/capabilities")
    public StudyEngineClient.Capabilities capabilities() {
        return quizzes.capabilities();
    }

    @GetMapping
    public List<GeneratedQuizService.Summary> list(@PathVariable UUID workspaceId) throws IOException {
        return quizzes.list(workspaceId);
    }

    @GetMapping("/{quizId}")
    public GeneratedQuizService.QuizView get(@PathVariable UUID workspaceId, @PathVariable UUID quizId) throws IOException {
        return quizzes.get(workspaceId, quizId);
    }

    @PostMapping("/{quizId}/attempts")
    @ResponseStatus(HttpStatus.CREATED)
    public GeneratedQuizService.Attempt submit(@PathVariable UUID workspaceId, @PathVariable UUID quizId,
                                                @Valid @RequestBody AttemptRequest request) throws IOException {
        return quizzes.submit(workspaceId, quizId, request.answers());
    }

    @GetMapping("/{quizId}/attempts")
    public List<GeneratedQuizService.Attempt> attempts(@PathVariable UUID workspaceId, @PathVariable UUID quizId) throws IOException {
        return quizzes.attempts(workspaceId, quizId);
    }

    public record GenerateRequest(@Size(max = 300) String query, @Min(1) @Max(8) int count, UUID materialId,
                                  @Pattern(regexp = "rules|reviewed|mistakes") String mode,
                                  @Pattern(regexp = "recent|last_week") String reviewPeriod) {}

    public record AttemptRequest(@NotEmpty @Size(max = 8) Map<@NotBlank @Size(max = 100) String,
            @NotBlank @Size(max = 100) String> answers) {}
}
