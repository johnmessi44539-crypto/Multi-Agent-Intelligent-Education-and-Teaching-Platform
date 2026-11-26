package com.echomind.education;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/education/workspaces/{workspaceId}")
@Tag(name = "EchoMind Tutor", description = "学习辅导和工作区学习资料")
public class EducationTutorController {

    private final EducationMaterials materials;
    private final EducationTutor tutor;

    public EducationTutorController(EducationMaterials materials, EducationTutor tutor) {
        this.materials = materials;
        this.tutor = tutor;
    }

    @GetMapping("/materials")
    public List<EducationMaterials.MaterialSummary> materials(@PathVariable UUID workspaceId) {
        return materials.list(workspaceId);
    }

    @PostMapping("/materials")
    @ResponseStatus(HttpStatus.CREATED)
    public EducationMaterials.MaterialSummary add(@PathVariable UUID workspaceId, @Valid @RequestBody MaterialInput input) {
        return materials.add(workspaceId, input.title(), input.content());
    }

    @DeleteMapping("/materials/{materialId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID workspaceId, @PathVariable UUID materialId) {
        materials.delete(workspaceId, materialId);
    }

    @PostMapping("/tutor")
    public EducationTutor.Answer tutor(@PathVariable UUID workspaceId, @Valid @RequestBody TutorInput input) {
        return tutor.answer(workspaceId, input);
    }

    public record MaterialInput(
            @NotBlank @Size(max = EducationMaterials.MAX_TITLE_LENGTH) String title,
            @NotBlank @Size(max = EducationMaterials.MAX_CONTENT_LENGTH) String content
    ) {}

    public record TutorInput(
            @NotBlank @Size(max = 100) String lessonId,
            @NotBlank @Size(max = 2_000) String message,
            @NotBlank @Pattern(regexp = "auto|explain|hint|review|quiz|mistakes") String mode,
            @Size(max = 8) List<@NotNull @Valid TutorTurn> history
    ) {}

    public record TutorTurn(
            @NotBlank @Pattern(regexp = "user|assistant") String role,
            @NotBlank @Size(max = 2_000) String content,
            @Pattern(regexp = "explain|hint|review") String mode
    ) {
        public TutorTurn(String role, String content) {
            this(role, content, null);
        }
    }
}
