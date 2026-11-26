package com.echomind.education;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
class TeachingSkills {
    private final Map<String, String> instructions = Map.of(
            "explain", read("education-explain"),
            "hint", read("education-hint"),
            "review", read("education-review"));

    String instructionsFor(String mode) {
        return instructions.getOrDefault(mode, "");
    }

    private static String read(String name) {
        var resource = new ClassPathResource("education/skills/" + name + ".md");
        try {
            String document = resource.getContentAsString(StandardCharsets.UTF_8);
            String[] parts = document.split("(?m)^---\\R", 3);
            String body = parts.length == 3 ? parts[2] : document;
            return "\n\n## " + name + "\n" + body.strip();
        } catch (IOException error) {
            throw new IllegalStateException("Could not load the teaching skill " + name, error);
        }
    }
}
