package com.echomind.education;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class EducationMaterials {

    static final int MAX_TITLE_LENGTH = 120;
    static final int MAX_CONTENT_LENGTH = 12_000;

    private static final int MAX_MATERIALS = 25;
    private static final int PREVIEW_LENGTH = 140;
    private static final TypeReference<List<Material>> MATERIALS_TYPE = new TypeReference<>() {};

    private final Path directory;
    private final ObjectMapper objectMapper;

    public EducationMaterials(@Value("${echomind.storage.data-dir:data}/education/materials") String directory,
                             ObjectMapper objectMapper) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.objectMapper = objectMapper;
    }

    public List<MaterialSummary> list(UUID workspaceId) {
        return read(workspaceId).stream().map(EducationMaterials::summarize).toList();
    }

    synchronized List<Material> read(UUID workspaceId) {
        Path file = file(workspaceId);
        if (Files.notExists(file)) {
            return List.of();
        }
        try {
            return List.copyOf(objectMapper.readValue(file.toFile(), MATERIALS_TYPE));
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "无法读取学习资料", ex);
        }
    }

    public synchronized MaterialSummary add(UUID workspaceId, String title, String content) {
        List<Material> materials = new ArrayList<>(read(workspaceId));
        if (materials.size() >= MAX_MATERIALS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此工作区最多可保存 25 份资料");
        }
        Material material = new Material(UUID.randomUUID(), title.strip(), content.strip());
        materials.addFirst(material);
        write(workspaceId, materials);
        return summarize(material);
    }

    public synchronized void delete(UUID workspaceId, UUID materialId) {
        List<Material> materials = new ArrayList<>(read(workspaceId));
        if (!materials.removeIf(material -> material.id().equals(materialId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到学习资料");
        }
        write(workspaceId, materials);
    }

    private Path file(UUID workspaceId) {
        return directory.resolve(workspaceId + ".json");
    }

    private void write(UUID workspaceId, List<Material> materials) {
        try {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, workspaceId + "-", ".tmp");
            try {
                objectMapper.writeValue(temporary.toFile(), materials);
                Path destination = file(workspaceId);
                try {
                    Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "无法保存学习资料", ex);
        }
    }

    private static MaterialSummary summarize(Material material) {
        String content = material.content().replaceAll("\\s+", " ");
        return new MaterialSummary(material.id(), material.title(), abbreviate(content, PREVIEW_LENGTH));
    }

    static String abbreviate(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end).stripTrailing() + "…";
    }

    record Material(UUID id, String title, String content) {}

    public record MaterialSummary(UUID id, String title, String preview) {}
}
