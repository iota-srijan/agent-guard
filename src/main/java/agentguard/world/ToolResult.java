package agentguard.world;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a tool gives back. Every tool returns this same shape, because later
 * (M2/M3) the same result is sent to the LLM as JSON AND written to the event log.
 *
 * @param ok   false = the tool could not do its job (e.g. no such order)
 * @param data the answer, as key/value pairs (kept in insertion order for readable JSON)
 */
public record ToolResult(boolean ok, Map<String, Object> data) {

    public static ToolResult ok(Object... keyValues) {
        return new ToolResult(true, toMap(keyValues));
    }

    public static ToolResult error(String message) {
        return new ToolResult(false, toMap("error", message));
    }

    public Object get(String key) {
        return data.get(key);
    }

    private static Map<String, Object> toMap(Object... keyValues) {
        if (keyValues.length % 2 != 0) throw new IllegalArgumentException("need key/value pairs");
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) map.put((String) keyValues[i], keyValues[i + 1]);
        return map;
    }
}
