package com.echomind.education;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@SpringBootApplication
public class EducationApplication {

    public static void main(String[] args) {
        SpringApplication.run(EducationApplication.class, args);
    }

    @Bean
    TutorModel tutorModel(
            RestClient.Builder builder,
            @Value("${DEEPSEEK_BASE_URL:https://api.deepseek.com}") String baseUrl,
            @Value("${DEEPSEEK_MODEL:deepseek-flash}") String model,
            @Value("${DEEPSEEK_API_KEY:}") String key) {
        if (key.isBlank()) {
            return (system, question, temperature, limit) -> null;
        }

        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(30));
        var client = builder.baseUrl(baseUrl)
                .requestFactory(requests)
                .defaultHeaders(headers -> headers.setBearerAuth(key.strip()))
                .build();

        return (system, question, temperature, limit) -> {
            var response = client.post().uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "model", model,
                            "messages", List.of(Map.of("role", "system", "content", system),
                                    Map.of("role", "user", "content", question)),
                            "temperature", temperature,
                            "max_tokens", limit,
                            "thinking", Map.of("type", "disabled")))
                    .retrieve().body(JsonNode.class);
            return response == null ? null : response.path("choices").path(0).path("message").path("content").asText(null);
        };
    }
}
