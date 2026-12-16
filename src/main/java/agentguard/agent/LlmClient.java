package agentguard.agent;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * "The LLM" as far as the agent loop is concerned: give it the chat so far and the tool menu,
 * get back its next message. That message either contains tool_calls ("press these buttons")
 * or plain content ("I'm done, here is my answer").
 *
 * It is an interface so tests can plug in a scripted fake LLM and run without Ollama.
 */
public interface LlmClient {

    JsonNode chat(List<JsonNode> messages, List<Map<String, Object>> tools) throws LlmException;

    class LlmException extends Exception {
        public LlmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
