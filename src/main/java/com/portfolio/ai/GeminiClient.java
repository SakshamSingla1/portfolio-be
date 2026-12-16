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
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;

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

    /** Google AI Studio keys (usually "AIza..."). */
    private static final String AI_STUDIO_BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    /** Vertex AI express-mode keys (Google Cloud, "AQ..."): global endpoint, no project or location. */
    private static final String VERTEX_EXPRESS_BASE = "https://aiplatform.googleapis.com/v1/publishers/google/models/";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${gemini.api-key:}")
    private String apiKey;

    @Value("${gemini.model:gemini-3.8-flash}")
    private String model;

    /** auto (pick from the key's format), ai-studio, or vertex. */
    @Value("${gemini.provider:auto}")
    private String provider;

    public GeminiClient(@AppConfig.AiRestTemplate RestTemplate restTemplate, ObjectMapper objectMapper) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    /** One conversation turn. {@code role} is "user" or "model" (Gemini's name for assistant). */
    public record Turn(String role, String text) {
    }

    public boolean isConfigured() {
        return !key().isEmpty();
    }

    private String key() {
        return apiKey == null ? "" : apiKey.trim();
    }

    /** Set once auto mode has found the key only works on Vertex AI express mode. */
    private volatile boolean vertexResolved;

    private String providerSetting() {
        return provider == null ? "auto" : provider.trim().toLowerCase();
    }

    private boolean isAutoProvider() {
        String p = providerSetting();
        return !(p.equals("vertex") || p.equals("vertex-express") || p.equals("ai-studio") || p.equals("gemini"));
    }

    /** auto: Google AI Studio first, Vertex AI express mode only after AI Studio refuses the key. */
    private boolean usesVertex() {
        String p = providerSetting();
        if (p.equals("vertex") || p.equals("vertex-express")) return true;
        if (p.equals("ai-studio") || p.equals("gemini")) return false;
        return vertexResolved;
    }

    public String getProvider() {
        return usesVertex() ? "vertex-express" : "ai-studio";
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
        // 2) JSON mode, with the schema spelled out in the prompt (also what Vertex AI accepts)
        Map<String, Object> legacy = new LinkedHashMap<>(base);
        legacy.put("responseMimeType", "application/json");
        // 3) no format: the prompt alone asks for JSON
        String jsonReminder = systemPrompt + "\n\nRespond with ONLY a JSON object matching this JSON Schema, no prose, no code fences:\n"
                + toJson(schema);

        String text;
        try {
            // Vertex AI doesn't know the responseFormat field, so skip straight to JSON mode there.
            if (usesVertex()) throw new RequestShapeRejected("skip responseFormat on Vertex AI");
            text = call(systemPrompt, turns, structured);
        } catch (RequestShapeRejected first) {
            try {
                text = call(jsonReminder, turns, legacy);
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

    private static String providerName(boolean vertex) {
        return vertex ? "Vertex AI (express mode)" : "Google AI Studio";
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

        boolean vertex = usesVertex();
        try {
            return send(vertex, body);
        } catch (KeyRejected first) {
            // In auto mode a key Google AI Studio refuses may be a Vertex AI express-mode key: try there once.
            if (!vertex && isAutoProvider()) {
                log.warn("Google AI Studio refused the key ({}); trying Vertex AI express mode", first.getMessage());
                try {
                    String out = send(true, body);
                    vertexResolved = true;
                    log.info("Gemini key works on Vertex AI express mode; using it from now on");
                    return out;
                } catch (KeyRejected second) {
                    throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                            "The Gemini API key was rejected by both Google AI Studio and Vertex AI - check GEMINI_API_KEY ("
                                    + second.getMessage() + ")");
                }
            }
            throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                    "The Gemini API key was rejected by " + providerName(vertex) + " - check GEMINI_API_KEY (" + first.getMessage() + ")");
        }
    }

    /** One POST to the chosen provider, with a single retry when Google is briefly unavailable. */
    private String send(boolean vertex, Map<String, Object> body) throws GenericException {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        // Header rather than ?key= so the key never ends up in a URL (and so never in an error log).
        headers.set("x-goog-api-key", key());
        String url = (vertex ? VERTEX_EXPRESS_BASE : AI_STUDIO_BASE) + model.trim() + ":generateContent";
        String where = providerName(vertex);

        for (int attempt = 1; ; attempt++) {
            try {
                String raw = restTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), String.class).getBody();
                return extractText(raw);
            } catch (HttpStatusCodeException e) {
                int status = e.getStatusCode().value();
                String detail = e.getResponseBodyAsString();
                log.error("Gemini ({}, model {}) call failed: HTTP {} {}", where, model, status, detail);

                if (status == 400 && detail != null && (detail.contains("API_KEY_INVALID") || detail.contains("API key not valid"))) {
                    throw new KeyRejected("HTTP 400, invalid key");
                }
                if (status == 401 || status == 403) {
                    throw new KeyRejected("HTTP " + status + (vertex ? ", check the Vertex AI API is enabled for the project" : ""));
                }
                if (status == 400) {
                    throw new RequestShapeRejected(detail);
                }
                if (status == 404) {
                    throw new GenericException(ExceptionCodeEnum.AI_SERVICE_NOT_CONFIGURED,
                            "Model '" + model + "' isn't available on " + where + " - set GEMINI_MODEL to a model your key can use");
                }
                if (status == 429) {
                    throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR,
                            "The AI service is busy right now (provider rate limit). Please try again in a minute");
                }
                if (status >= 500 && attempt == 1) {
                    pause();
                    continue;
                }
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, status >= 500
                        ? where + " is temporarily unavailable (HTTP " + status + "). Please try again shortly"
                        : "The AI service failed (HTTP " + status + " from " + where + "), please try again");
            } catch (ResourceAccessException e) {
                boolean timedOut = e.getCause() instanceof SocketTimeoutException;
                log.error("Gemini ({}, model {}) {}", where, model, timedOut ? "timed out" : "could not be reached", e);
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR, timedOut
                        ? "The AI took too long to answer. Please try again, or switch GEMINI_MODEL to a faster model"
                        : "Couldn't reach " + where + ". Please try again");
            } catch (GenericException | KeyRejected | RequestShapeRejected e) {
                throw e;
            } catch (Exception e) {
                log.error("Gemini ({}, model {}) call failed", where, model, e);
                throw new GenericException(ExceptionCodeEnum.AI_SERVICE_ERROR,
                        "The AI service failed (" + e.getClass().getSimpleName() + "), please try again");
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1200);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /** The provider refused the key itself (not the request); auto mode may try the other provider. */
    private static class KeyRejected extends RuntimeException {
        KeyRejected(String message) {
            super(message);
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
