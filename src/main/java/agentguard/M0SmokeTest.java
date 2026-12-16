package agentguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * M0 smoke test: can we get ONE tool call out of the local LLM?
 *
 * We tell the LLM that a tool called lookup_order exists, then ask about order A17.
 * Success = the LLM answers with "call lookup_order with order_id A17",
 * NOT with a normal text reply. We only print the call; nothing is run yet.
 *
 * Run:  mvnw.cmd -q compile exec:java
 * Optional: set OLLAMA_MODEL to try another model (default qwen2.5:7b).
 */
public class M0SmokeTest {

    static final String OLLAMA_URL = "http://localhost:11434/api/chat";

    public static void main(String[] args) throws Exception {
        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "qwen2.5:7b");
        ObjectMapper json = new ObjectMapper();

        // 1. Describe the tool (the "button") so the LLM knows it exists.
        Map<String, Object> lookupOrderTool = Map.of(
                "type", "function",
                "function", Map.of(
                        "name", "lookup_order",
                        "description", "Look up an order by its id. Returns the amount and purchase date.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "order_id", Map.of("type", "string", "description", "e.g. A17")),
                                "required", List.of("order_id"))));

        // 2. The request: a system rule + Riya's message.
        Map<String, Object> body = Map.of(
                "model", model,
                "stream", false,
                "messages", List.of(
                        Map.of("role", "system", "content",
                                "You are a refund agent. Use the tools. Never guess order details."),
                        Map.of("role", "user", "content",
                                "Hi, I'm Riya. I want a refund of 800 rupees for order A17.")),
                "tools", List.of(lookupOrderTool));

        HttpRequest request = HttpRequest.newBuilder(URI.create(OLLAMA_URL))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofMinutes(3)) // first call loads the model into memory, can be slow
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();

        System.out.println("Asking " + model + " ...");
        HttpResponse<String> response;
        try {
            response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.ConnectException e) {
            System.out.println("FAIL: Ollama is not running on localhost:11434. Start the Ollama app and retry.");
            return;
        }
        if (response.statusCode() != 200) {
            System.out.println("FAIL: HTTP " + response.statusCode() + " -> " + response.body());
            System.out.println("(If it says model not found, run: ollama pull " + model + ")");
            return;
        }

        // 3. Did the LLM choose a button, or just talk?
        JsonNode message = json.readTree(response.body()).path("message");
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray() && !toolCalls.isEmpty()) {
            for (JsonNode call : toolCalls) {
                String name = call.path("function").path("name").asText();
                JsonNode arguments = call.path("function").path("arguments");
                System.out.println("PASS: the LLM wants to call " + name + " with " + arguments);
            }
        } else {
            System.out.println("NO TOOL CALL. The LLM replied with text instead:");
            System.out.println(message.path("content").asText());
        }
    }
}
