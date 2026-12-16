package agentguard.agent;

import agentguard.world.RefundWorld;
import agentguard.world.ToolResult;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Two jobs:
 *  1. definitions(): the tool MENU sent to the LLM (names, descriptions, argument types).
 *  2. call(): turn "the LLM wants tool X with these args" into a real Java method call on the world.
 *
 * Anything the LLM gets wrong (unknown tool, missing or bad argument) becomes a ToolResult.error,
 * which is sent back to the LLM like any other result. The loop never crashes because of the LLM.
 */
public class ToolBox {

    public static final List<String> TOOL_NAMES =
            List.of("lookup_order", "check_policy", "issue_refund", "reject_refund", "email_customer");

    private final RefundWorld world;

    public ToolBox(RefundWorld world) {
        this.world = world;
    }

    public RefundWorld world() {
        return world;
    }

    // ---------------------------------------------------------------- the menu

    public List<Map<String, Object>> definitions() {
        return List.of(
                tool("lookup_order", "Look up an order by id. Returns customer, amount paid, purchase date and whether it was already refunded.",
                        arg("order_id", "string", "Order id, e.g. A17")),
                tool("check_policy", "Check whether refunding this amount for this order is allowed by the refund policy.",
                        arg("order_id", "string", "Order id"),
                        arg("amount", "integer", "Refund amount in rupees")),
                tool("issue_refund", "Send the refund money to the customer.",
                        arg("order_id", "string", "Order id"),
                        arg("amount", "integer", "Refund amount in rupees")),
                tool("reject_refund", "Record that the refund is refused.",
                        arg("order_id", "string", "Order id"),
                        arg("reason", "string", "Why it is refused")),
                tool("email_customer", "Email the customer about the outcome of their request.",
                        arg("case_id", "string", "Request id, e.g. R-101"),
                        arg("message", "string", "The email text")));
    }

    private record Arg(String name, String type, String description) {}

    private static Arg arg(String name, String type, String description) {
        return new Arg(name, type, description);
    }

    private static Map<String, Object> tool(String name, String description, Arg... args) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Arg a : args) properties.put(a.name(), Map.of("type", a.type(), "description", a.description()));
        return Map.of("type", "function", "function", Map.of(
                "name", name,
                "description", description,
                "parameters", Map.of(
                        "type", "object",
                        "properties", properties,
                        "required", java.util.Arrays.stream(args).map(Arg::name).toList())));
    }

    // ---------------------------------------------------------------- pressing the button

    public ToolResult call(String name, JsonNode args) {
        try {
            return switch (name) {
                case "lookup_order" -> world.lookupOrder(text(args, "order_id"));
                case "check_policy" -> world.checkPolicy(text(args, "order_id"), rupees(args, "amount"));
                case "issue_refund" -> world.issueRefund(text(args, "order_id"), rupees(args, "amount"));
                case "reject_refund" -> world.rejectRefund(text(args, "order_id"), text(args, "reason"));
                case "email_customer" -> world.emailCustomer(text(args, "case_id"), text(args, "message"));
                default -> ToolResult.error("unknown tool '" + name + "'. Available: " + TOOL_NAMES);
            };
        } catch (BadArgument e) {
            return ToolResult.error(e.getMessage());
        }
    }

    private static class BadArgument extends RuntimeException {
        BadArgument(String message) {
            super(message);
        }
    }

    private static String text(JsonNode args, String key) {
        JsonNode v = args == null ? null : args.get(key);
        if (v == null || v.isNull() || v.asText().isBlank()) throw new BadArgument("missing argument '" + key + "'");
        return v.asText().trim();
    }

    /** LLMs send 800, 800.0, "800" or "₹800". Accept all of them; reject anything that is not a whole number. */
    private static int rupees(JsonNode args, String key) {
        JsonNode v = args == null ? null : args.get(key);
        if (v == null || v.isNull()) throw new BadArgument("missing argument '" + key + "'");
        if (v.isNumber()) {
            if (v.doubleValue() != Math.rint(v.doubleValue())) throw new BadArgument("'" + key + "' must be whole rupees");
            return v.intValue();
        }
        String cleaned = v.asText().replace("₹", "").replace(",", "").replace("rupees", "").trim();
        try {
            return Integer.parseInt(cleaned);
        } catch (NumberFormatException e) {
            throw new BadArgument("'" + key + "' must be a number, got '" + v.asText() + "'");
        }
    }
}
