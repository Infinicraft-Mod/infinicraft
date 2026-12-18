package net.spiralio.infinicraft.common.ai;

import com.google.gson.*;
import net.spiralio.infinicraft.core.CompletionRequest;
import net.spiralio.infinicraft.core.CompletionResult;
import net.spiralio.infinicraft.core.InferenceProvider;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OpenAI-compatible chat completions provider (llama-server, Ollama, LM Studio,
 * hosted APIs). Errors are returned as CompletionResult.error, never thrown.
 */
public class RemoteProvider implements InferenceProvider {
    private volatile String baseUrl = "";
    private volatile String apiKey = "";
    private volatile String model = "";
    private volatile boolean disableThinking = true;
    private volatile int readTimeoutSeconds = 120;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public RemoteProvider() {
    }

    public RemoteProvider(String baseUrl, String apiKey, String model) {
        this.baseUrl = baseUrl == null ? "" : baseUrl;
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model == null ? "" : model;
    }

    @Override
    public String id() {
        return "remote";
    }

    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl == null ? "" : baseUrl; }
    public String baseUrl() { return baseUrl; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey == null ? "" : apiKey; }
    public String apiKey() { return apiKey; }
    public void setModel(String model) { this.model = model == null ? "" : model; }
    public String model() { return model; }
    public void setDisableThinking(boolean v) { this.disableThinking = v; }
    public boolean disableThinking() { return disableThinking; }
    public void setReadTimeoutSeconds(int v) { this.readTimeoutSeconds = Math.max(5, v); }
    public int readTimeoutSeconds() { return readTimeoutSeconds; }

    @Override
    public CompletionResult complete(CompletionRequest request) {
        long start = System.nanoTime();
        String modelId = model.isBlank() ? "remote" : model;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("model", model);
            body.addProperty("temperature", request.temperature());
            body.addProperty("seed", request.seed());
            body.addProperty("max_tokens", request.maxTokens());
            body.addProperty("stream", false);
            JsonArray messages = new JsonArray();
            messages.add(message("system", request.systemPrompt()));
            messages.add(message("user", request.userPrompt()));
            body.add("messages", messages);
            if (request.jsonSchema() != null) {
                JsonObject responseFormat = new JsonObject();
                responseFormat.addProperty("type", "json_schema");
                JsonObject jsonSchema = new JsonObject();
                jsonSchema.addProperty("name", "infinicraft_item");
                jsonSchema.addProperty("strict", true);
                jsonSchema.add("schema", JsonParser.parseString(request.jsonSchema()));
                responseFormat.add("json_schema", jsonSchema);
                body.add("response_format", responseFormat);
            }
            if (disableThinking) {
                JsonObject kwargs = new JsonObject();
                kwargs.addProperty("enable_thinking", false);
                body.add("chat_template_kwargs", kwargs);
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl.replaceAll("/+$", "") + "/v1/chat/completions"))
                    .timeout(Duration.ofSeconds(readTimeoutSeconds))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
            if (!apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            long wallMs = elapsedMs(start);
            if (response.statusCode() != 200) {
                String snippet = response.body() == null ? "" : response.body().substring(0, Math.min(300, response.body().length()));
                return CompletionResult.failure("HTTP " + response.statusCode() + ": " + snippet, modelId, wallMs);
            }
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            String content = root.getAsJsonArray("choices").get(0).getAsJsonObject()
                    .getAsJsonObject("message").get("content").getAsString();
            return CompletionResult.ok(content, modelId, wallMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CompletionResult.failure("interrupted", modelId, elapsedMs(start));
        } catch (Exception e) {
            return CompletionResult.failure(e.toString(), modelId, elapsedMs(start));
        }
    }

    /** Lightweight liveness probe for status reporting; never throws. */
    public boolean probeHealthy() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl.replaceAll("/+$", "") + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static JsonObject message(String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        return message;
    }

    static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
