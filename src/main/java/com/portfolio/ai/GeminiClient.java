package com.portfolio.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.config.AppConfig;
import com.portfolio.enums.ExceptionCodeEnum;
import com.portfolio.exceptions.GenericException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal Google Gemini client over plain HTTP (no SDK dependency), mirroring how the earlier
 * Anthropic integration was built. Two entry points:
 * <ul>
 *   <li>{@link #generateText} - free text (drafts).</li>
 *   <li>{@link #generateJson} - JSON matching a schema (insights, copilot proposals, commands).</li>
 * </ul>
 * JSON mode is requested with the documented {@code generationConfig.responseFormat.text}
 * shape. If the API rejects that request shape (400), it retries with the older
 * {@code responseMimeType} field, then with no format at all, and parses JSON leniently out of
 * the text - so a change in Google's request format degrades gracefully instead of breaking.
 */
@Slf4j
@Component
public class GeminiClient {

    private static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${gemini.api-key:}")
    private String apiKey;

    @Value("${gemini.model:gemini-3.8-flash}")
    private String model;

    public GeminiClient(@AppConfig.AiRestTemplate RestTemplate restTemplate, ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    /** One conversation turn. {@code role} is "user" or "model" (Gemini's name for assistant). */
    public record Turn(String role, String text) {
    }

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    public String getModel() {
        return model;
    }

    public String generateText(String systemPrompt, List<Turn> turns, double temperature, int maxOutputTokens)
            throws GenericException {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("temperature", temperature);
        config.put("maxOutputTokens", maxOutputTokens);
        String text;
        try {
            text = call(systemPrompt, turns, config);
        } catch (RequestShapeRejected e) {
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI service rejected the request, please try again");
        }
        if (text == null || text.isBlank()) {
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI assistant returned an empty answer, please try again");
        }
        return text.trim();
    }

    public JsonNode generateJson(String systemPrompt, List<Turn> turns, Map<String, Object> schema,
                                 double temperature, int maxOutputTokens) throws GenericException {
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("temperature", temperature);
        base.put("maxOutputTokens", maxOutputTokens);

        // 1) documented structured-output shape
        Map<String, Object> structured = new LinkedHashMap<>(base);
        structured.put("responseFormat", Map.of("text", Map.of("mimeType", "application/json", "schema", schema)));
        // 2) older JSON-mode field
        Map<String, Object> legacy = new LinkedHashMap<>(base);
        legacy.put("responseMimeType", "application/json");
        // 3) no format: the prompt alone asks for JSON
        String jsonReminder = systemPrompt + "\n\nRespond with ONLY a JSON object matching this JSON Schema, no prose, no code fences:\n"
                + toJson(schema);

        String text;
        try {
            text = call(systemPrompt, turns, structured);
        } catch (RequestShapeRejected first) {
            try {
                text = call(systemPrompt, turns, legacy);
            } catch (RequestShapeRejected second) {
                try {
                    text = call(jsonReminder, turns, base);
                } catch (RequestShapeRejected third) {
                    throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI service rejected the request, please try again");
                }
            }
        }
        return parseLenient(text);
    }

    // ── internals ──────────────────────────────────────────────────────────────────────────

    /** Thrown internally when Gemini answers 400 to a request shape, so a fallback can be tried. */
    private static class RequestShapeRejected extends RuntimeException {
        RequestShapeRejected(String message) {
            super(message);
        }
    }

    private String call(String systemPrompt, List<Turn> turns, Map<String, Object> generationConfig) throws GenericException {
        if (!isConfigured()) {
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                    "AI features aren't configured yet - set GEMINI_API_KEY on the server to enable them");
        }

        List<Map<String, Object>> contents = new ArrayList<>();
        for (Turn t : turns) {
            contents.add(Map.of(
                    "role", "model".equals(t.role()) ? "model" : "user",
                    "parts", List.of(Map.of("text", t.text() == null ? "" : t.text()))));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))));
        body.put("contents", contents);
        body.put("generationConfig", generationConfig);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-goog-api-key", apiKey);

        try {
            String raw = restTemplate.exchange(
                    BASE_URL + model + ":generateContent", HttpMethod.POST, new HttpEntity<>(body, headers), String.class
            ).getBody();
            return extractText(raw);
        } catch (HttpClientErrorException.BadRequest e) {
            String detail = e.getResponseBodyAsString();
            // An invalid key is also a 400 on this API; that is not a request-shape problem.
            if (detail != null && detail.contains("API_KEY_INVALID")) {
                log.error("Gemini rejected the API key: {}", detail);
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                        "The configured Gemini API key was rejected - check GEMINI_API_KEY");
            }
            log.warn("Gemini rejected the request shape, trying a fallback: {}", detail);
            throw new RequestShapeRejected(detail);
        } catch (HttpStatusCodeException e) {
            int status = e.getStatusCode().value();
            log.error("Gemini call failed: HTTP {} {}", status, e.getResponseBodyAsString());
            if (status == 429) {
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR,
                        "The AI service is busy right now (provider rate limit). Please try again in a minute");
            }
            if (status == 401 || status == 403) {
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                        "The Gemini API key isn't authorised for model " + model + " - check GEMINI_API_KEY / GEMINI_MODEL");
            }
            if (status == 404) {
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                        "Gemini model '" + model + "' was not found - check GEMINI_MODEL");
            }
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI service failed, please try again");
        } catch (GenericException e) {
            throw e;
        } catch (Exception e) {
            log.error("Gemini call failed", e);
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI service failed, please try again");
        }
    }

    /** Concatenates candidates[0].content.parts[*].text, skipping "thought" parts. */
    private String extractText(String raw) throws GenericException {
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode candidate = root.path("candidates").path(0);
            String finish = candidate.path("finishReason").asText("");
            if ("SAFETY".equals(finish) || "PROHIBITED_CONTENT".equals(finish) || "BLOCKLIST".equals(finish)) {
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR,
                        "The AI declined to answer that request. Try rephrasing it");
            }
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : candidate.path("content").path("parts")) {
                if (part.path("thought").asBoolean(false)) continue;
                sb.append(part.path("text").asText(""));
            }
            return sb.toString();
        } catch (GenericException e) {
            throw e;
        } catch (Exception e) {
            log.error("Could not read Gemini response: {}", raw, e);
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI service returned an unreadable answer");
        }
    }

    /** Parses JSON that may be wrapped in ```json fences or surrounded by stray prose. */
    private JsonNode parseLenient(String text) throws GenericException {
        if (text == null) {
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI assistant returned an empty answer");
        }
        String t = text.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```\\s*$", "");
        }
        int start = t.indexOf('{');
        int end = t.lastIndexOf('}');
        if (start >= 0 && end > start) {
            t = t.substring(start, end + 1);
        }
        try {
            return objectMapper.readTree(t);
        } catch (Exception e) {
            log.error("Gemini returned non-JSON where JSON was expected: {}", text);
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, "The AI assistant returned an unexpected answer, please try again");
        }
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return String.valueOf(o);
        }
    }
}
