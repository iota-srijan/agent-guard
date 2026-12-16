package agentguard.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Talks to the local Ollama server (POST /api/chat). */
public class OllamaClient implements LlmClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String url;
    private final String model;
    private final double temperature;
    private final Integer seed;
    private final HttpClient http = HttpClient.newHttpClient();

    /**
     * @param temperature 0 = most repeatable answers; higher = more varied (and more mistakes)
     * @param seed        fixed seed makes runs repeatable; null = random each time
     */
    public OllamaClient(String model, double temperature, Integer seed) {
        this("http://localhost:11434/api/chat", model, temperature, seed);
    }

    public OllamaClient(String url, String model, double temperature, Integer seed) {
        this.url = url;
        this.model = model;
        this.temperature = temperature;
        this.seed = seed;
    }

    public String model() {
        return model;
    }

    @Override
    public JsonNode chat(List<JsonNode> messages, List<Map<String, Object>> tools) throws LlmException {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", temperature);
        if (seed != null) options.put("seed", seed);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("messages", messages);
        body.put("tools", tools);
        body.put("options", options);

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofMinutes(3))
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new LlmException("Ollama HTTP " + response.statusCode() + ": " + response.body(), null);
            }
            return JSON.readTree(response.body()).path("message");
        } catch (LlmException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("interrupted while waiting for Ollama", e);
        } catch (Exception e) {
            throw new LlmException("could not reach Ollama at " + url + " (is it running?)", e);
        }
    }
}
