package com.echomind.education;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Component
class StudyEngineClient {
    private final RestClient client;
    private final RestClient quickClient;

    StudyEngineClient(RestClient.Builder builder, @Value("${EDUCATION_ENGINE_URL:http://127.0.0.1:8090}") String baseUrl) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(56));
        JdkClientHttpRequestFactory quickRequests = new JdkClientHttpRequestFactory(http);
        quickRequests.setReadTimeout(Duration.ofSeconds(3));
        client = builder.clone().baseUrl(baseUrl).requestFactory(requests).build();
        quickClient = builder.baseUrl(baseUrl).requestFactory(quickRequests).build();
    }

    Capabilities capabilities() {
        try {
            Capabilities result = quickClient.get().uri("/health").retrieve().body(Capabilities.class);
            return result == null ? new Capabilities(false) : result;
        } catch (RestClientException ex) {
            return new Capabilities(false);
        }
    }

    String resolveIntent(String message, List<String> allowed) {
        try {
            IntentResponse result = quickClient.post().uri("/intents/resolve")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new IntentRequest(message, allowed)).retrieve().body(IntentResponse.class);
            return result == null ? null : result.intent();
        } catch (RestClientException ex) {
            return null;
        }
    }

    Result generate(String query, int count, List<EducationMaterials.Material> sources, String mode) {
        return generate(new Request(sources, query, count, mode, List.of()));
    }

    Result generateFromMistakes(String query, int count, List<MistakeReviewHistory.Candidate> candidates) {
        return generate(new Request(candidates.stream().map(MistakeReviewHistory.Candidate::source).toList(), query, count, "mistakes",
                candidates.stream().map(MistakeReviewHistory.Candidate::mistake).toList()));
    }

    private Result generate(Request request) {
        try {
            Result result = client.post().uri("/quizzes/generate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request).retrieve().body(Result.class);
            if (result == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "学习引擎没有返回出题结果");
            }
            return result;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 422) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        detail(ex, "当前资料无法生成所选数量的题目。可以减少题数、修改主题或添加资料。"));
            }
            if (!"rules".equals(request.mode()) && ex.getStatusCode().value() == 502) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        detail(ex, "模型出题未通过检索或审查，请重试。"));
            }
            if (!"rules".equals(request.mode()) && ex.getStatusCode().value() == 503) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        detail(ex, "出题模型暂不可用，请检查学习引擎的模型配置。"));
            }
            throw unavailable(ex);
        } catch (RestClientException ex) {
            throw unavailable(ex);
        }
    }

    private static String detail(RestClientResponseException ex, String fallback) {
        try {
            EngineError error = ex.getResponseBodyAs(EngineError.class);
            if (error != null && error.detail() != null && !error.detail().isBlank()) {
                return error.detail();
            }
        } catch (RestClientException | IllegalStateException ignored) {
            // A structured error body may be absent or use a different schema.
        }
        return fallback;
    }

    private ResponseStatusException unavailable(RestClientException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "出题服务不可用，请检查 LangGraph 学习引擎和 MCP 检索服务后重试。", cause);
    }

    private record Request(List<EducationMaterials.Material> sources, String query, int count, String mode,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<MistakeReviewHistory.Mistake> mistakes) {}
    private record IntentRequest(String message, List<String> allowed) {}
    private record IntentResponse(String intent) {}
    private record EngineError(String detail) {}

    record Capabilities(boolean reviewedConfigured) {}
    record Result(List<GeneratedQuizService.Question> questions, List<GeneratedQuizService.Step> steps,
                  String mode, List<GeneratedQuizService.ModelCall> modelCalls, UUID focusSourceId) {}
}
