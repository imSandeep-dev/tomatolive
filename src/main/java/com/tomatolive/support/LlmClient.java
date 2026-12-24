package com.tomatolive.support;

import java.time.Duration;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Minimal OpenAI-compatible chat client (works with Groq and Gemini's OpenAI endpoint). */
@Component
public class LlmClient {
    private final RestClient http;
    private final JsonMapper json;
    private final String model, key;

    LlmClient(JsonMapper json, @Value("${app.llm.base-url}") String base,
              @Value("${app.llm.api-key:}") String key, @Value("${app.llm.model:}") String model) {
        var factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().baseUrl(base).requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + key).build();
        this.json = json;
        this.key = key;
        this.model = model;
    }

    public boolean enabled() { return !key.isBlank() && !model.isBlank(); }

    public String chat(String system, String user, List<Map<String, Object>> tools,
                       BiFunction<String, JsonNode, Object> runner, List<String> used) {
        List<Object> messages = new ArrayList<>(List.of(
                Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
        for (int round = 0; round < 3; round++) {
            JsonNode res = http.post().uri("/chat/completions").contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", model, "messages", messages, "tools", tools, "temperature", 0))
                    .retrieve().body(JsonNode.class);
            JsonNode msg = res.path("choices").path(0).path("message");
            JsonNode calls = msg.path("tool_calls");
            if (!calls.isArray() || calls.size() == 0) {
                String text = msg.path("content").asString("");
                if (text.isBlank()) throw new IllegalStateException("empty LLM answer");
                return text;
            }
            messages.add(json.convertValue(msg, Map.class));
            for (JsonNode c : calls) {
                String name = c.path("function").path("name").asString("");
                JsonNode args = json.readTree(c.path("function").path("arguments").asString("{}"));
                used.add(name);
                messages.add(Map.of("role", "tool", "tool_call_id", c.path("id").asString(""),
                        "name", name, "content", json.writeValueAsString(runner.apply(name, args))));
            }
        }
        throw new IllegalStateException("too many tool rounds");
    }
}