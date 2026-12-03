package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.common.BusinessException;

/**
 * Gọi API Chat Completions kiểu OpenAI. Mọi lỗi mạng, quá giờ, mã HTTP lỗi đều thành 503 AI_UNAVAILABLE.
 * Không bao giờ đưa khoá API vào thông báo lỗi hay log.
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final long MAX_RETRY_AFTER_MS = 3000;

    private final ObjectMapper om = new ObjectMapper();
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final HttpClient http;

    public LlmClient(@Value("${llm.base-url}") String baseUrl,
                     @Value("${llm.api-key}") String apiKey,
                     @Value("${llm.model}") String model,
                     @Value("${llm.timeout-seconds}") int timeoutSeconds) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.timeoutSeconds = timeoutSeconds;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds)).build();
    }

    public String model() {
        return model;
    }

    /** Gửi một cuộc hội thoại (system + user), trả nội dung choices[0].message.content. */
    public String chat(String systemPrompt, String userPrompt) {
        HttpRequest request;
        try {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "temperature", 0.2,
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)));
            request = HttpRequest.newBuilder(URI.create(stripTrailingSlash(baseUrl) + "/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body)))
                    .build();
        } catch (Exception e) {
            log.warn("Không dựng được request tới LLM: {}", e.getClass().getSimpleName());
            throw unavailable();
        }

        HttpResponse<String> res = send(request);
        if (res.statusCode() == 429) {
            // Vượt hạn mức: chờ (Retry-After, tối đa 3 giây) rồi thử lại đúng một lần.
            sleep(retryAfterMillis(res));
            res = send(request);
        }
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            log.warn("LLM trả mã HTTP {}", res.statusCode());
            throw unavailable();
        }
        try {
            JsonNode content = om.readTree(res.body()).path("choices").path(0).path("message").path("content");
            return content.isTextual() ? content.asText() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException | RuntimeException e) {
            log.warn("Không gọi được LLM: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static long retryAfterMillis(HttpResponse<String> res) {
        long ms = 1000;
        String h = res.headers().firstValue("Retry-After").orElse(null);
        if (h != null) {
            try {
                ms = (long) (Double.parseDouble(h.trim()) * 1000);
            } catch (NumberFormatException ignored) {
                // giữ giá trị mặc định
            }
        }
        return Math.max(0, Math.min(ms, MAX_RETRY_AFTER_MS));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private static String stripTrailingSlash(String s) {
        return s != null && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                "Dịch vụ AI tạm thời không phản hồi");
    }
}
