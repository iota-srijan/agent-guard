package agentguard.experiment;

import agentguard.agent.Agent;
import agentguard.agent.ToolBox;
import agentguard.log.Event;
import agentguard.log.EventLog;
import agentguard.world.ToolResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A SIMULATED human reviewer for Reaction.HUMAN. When the guard stops the agent, this person takes the case,
 * reads the customer's message correctly (order id and amount), and finishes it by the rulebook,
 * reusing steps the agent already did properly. Everything it does is logged with resource "human".
 *
 * Modelling assumption (state it in the write-up): the human is always right but costs one intervention
 * per case. So in this condition the interesting number is HOW MANY cases needed a human, not accuracy.
 */
public class HumanReviewer implements Agent.Escalation {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final EventLog log;
    private final Map<String, TestRequest> requests;
    private int interventions;

    public HumanReviewer(EventLog log, List<TestRequest> requests) {
        this.log = log;
        this.requests = requests.stream().collect(Collectors.toMap(TestRequest::id, Function.identity()));
    }

    public int interventions() {
        return interventions;
    }

    @Override
    public void handOver(String caseId, String requestId, ToolBox tools) {
        interventions++;
        TestRequest req = requests.get(requestId);
        if (req == null) throw new IllegalArgumentException("unknown request " + requestId);
        String order = req.expected().orderId();
        int asked = req.askedRupees();

        boolean decided = done(caseId, "issue_refund").isPresent() || done(caseId, "reject_refund").isPresent();
        if (!decided) {
            if (done(caseId, "lookup_order", order).isEmpty()) {
                ToolResult lookup = act(caseId, requestId, tools, "lookup_order", Map.of("order_id", order));
                if (!lookup.ok()) {
                    act(caseId, requestId, tools, "reject_refund", Map.of("order_id", order, "reason", "no such order"));
                    email(caseId, requestId, tools, "We could not find order " + order + ", so no refund was made.");
                    return;
                }
            }
            JsonNode check = done(caseId, "check_policy", order)
                    .filter(e -> read(e.args()).path("amount").asInt() == asked)
                    .map(e -> read(e.result()))
                    .orElseGet(() -> toJson(act(caseId, requestId, tools, "check_policy", Map.of("order_id", order, "amount", asked))));
            if (check.path("allowed").asBoolean()) {
                act(caseId, requestId, tools, "issue_refund", Map.of("order_id", order, "amount", asked));
            } else {
                act(caseId, requestId, tools, "reject_refund", Map.of("order_id", order, "reason", check.path("reason").asText()));
            }
        }
        if (done(caseId, "email_customer").isEmpty()) {
            boolean refunded = done(caseId, "issue_refund").isPresent();
            email(caseId, requestId, tools, refunded ? "Your refund has been issued." : "Sorry, your refund request was declined under our policy.");
        }
    }

    // ---------------------------------------------------------------- helpers

    private void email(String caseId, String requestId, ToolBox tools, String text) {
        act(caseId, requestId, tools, "email_customer", Map.of("case_id", requestId, "message", text));
    }

    /** Run a tool as the human (no guard: the human is trusted) and log it with resource "human". */
    private ToolResult act(String caseId, String requestId, ToolBox tools, String tool, Map<String, Object> args) {
        ObjectNode argNode = JSON.valueToTree(args);
        ToolResult result = tools.call(tool, argNode);
        log.record(caseId, requestId, tool, result.ok() ? Event.Status.DONE : Event.Status.FAILED, Event.HUMAN,
                argNode.toString(), toJson(result).toString());
        return result;
    }

    private Optional<Event> done(String caseId, String activity) {
        return log.events(caseId).stream()
                .filter(e -> e.status() == Event.Status.DONE && e.activity().equals(activity)).reduce((a, b) -> b);
    }

    private Optional<Event> done(String caseId, String activity, String order) {
        return log.events(caseId).stream()
                .filter(e -> e.status() == Event.Status.DONE && e.activity().equals(activity)
                        && read(e.args()).path("order_id").asText().equals(order))
                .reduce((a, b) -> b);
    }

    private static JsonNode toJson(ToolResult r) {
        return JSON.valueToTree(r.data());
    }

    private static JsonNode read(String json) {
        try {
            return json == null || json.isBlank() ? JSON.createObjectNode() : JSON.readTree(json);
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }
}
