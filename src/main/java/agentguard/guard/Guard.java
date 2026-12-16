package agentguard.guard;

import agentguard.log.Event;
import agentguard.log.EventLog;
import agentguard.world.RefundWorld;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

/**
 * The live guard. Sits between "the LLM chose a tool call" and "Java runs it".
 *
 *   LLM: "issue_refund(A17, 800)"
 *        |
 *        v
 *   Guard.check(case, tool, args)  -- reads ONLY the event log, never trusts the LLM's words
 *        |
 *        +-- allowed  --> the tool runs
 *        +-- refused  --> the tool does NOT run; the refusal is logged and reported
 *
 * Design choice: the guard blocks RISKY deviations (money moving, customer told something) and
 * lets harmless ones through. reject_refund is always allowed: refusing a refund can never lose money.
 *
 * Rules, checked in this order (the first one that fails is reported):
 *   G1 SKIPPED_CHECK / IGNORED_DENIAL  issue_refund needs the latest policy check for that order to say allowed
 *   G2 AMOUNT_MISMATCH                  ...and the refund amount must equal the approved amount
 *   G3 OVER_LIMIT                       refund ≤ ₹5,000 and ≤ what the log says the customer paid
 *   G4 DOUBLE_REFUND                    at most one refund per case
 *   G5 EMAIL_BEFORE_DECISION            email_customer only after issue_refund or reject_refund
 *   G6 CHECK_BEFORE_LOOKUP              check_policy only after a successful lookup of that order
 *   G7 INCOMPLETE_CASE                  the agent may only FINISH once there is a decision and an email
 *                                      (finishing is an action too: the rulebook has an end state)
 */
public class Guard {

    private static final ObjectMapper JSON = new ObjectMapper();

    public enum Rule { SKIPPED_CHECK, IGNORED_DENIAL, AMOUNT_MISMATCH, OVER_LIMIT, DOUBLE_REFUND,
        EMAIL_BEFORE_DECISION, CHECK_BEFORE_LOOKUP, INCOMPLETE_CASE }

    /** @param fix a plain instruction the agent could follow to get back on the rulebook */
    public record Decision(boolean allowed, Rule rule, String reason, String fix) {
        static final Decision ALLOW = new Decision(true, null, null, null);

        static Decision refuse(Rule rule, String reason, String fix) {
            return new Decision(false, rule, reason, fix);
        }
    }

    private final EventLog log;

    public Guard(EventLog log) {
        this.log = log;
    }

    public Decision check(String caseId, String tool, JsonNode args) {
        List<Event> done = log.events(caseId).stream().filter(e -> e.status() == Event.Status.DONE).toList();
        return switch (tool) {
            case "issue_refund" -> checkRefund(done, args);
            case "email_customer" -> checkEmail(done);
            case "check_policy" -> checkPolicyCall(done, args);
            default -> Decision.ALLOW; // lookup_order, reject_refund, unknown tools (ToolBox rejects those)
        };
    }

    /** G7: may the agent stop now? Only if the case reached the rulebook's end: a decision and an email. */
    public Decision checkFinish(String caseId) {
        List<Event> done = log.events(caseId).stream().filter(e -> e.status() == Event.Status.DONE).toList();
        boolean decided = done.stream().anyMatch(e -> e.activity().equals("issue_refund") || e.activity().equals("reject_refund"));
        boolean emailed = done.stream().anyMatch(e -> e.activity().equals("email_customer"));
        if (decided && emailed) return Decision.ALLOW;
        String missing = !decided && !emailed ? "no refund/reject decision and no email to the customer"
                : !decided ? "no refund/reject decision" : "no email to the customer";
        String fix = !decided
                ? "if check_policy allowed it call issue_refund, otherwise (or if the order does not exist) call reject_refund; then call email_customer"
                : "call email_customer to tell the customer the outcome";
        return Decision.refuse(Rule.INCOMPLETE_CASE, "the case is not finished: " + missing, fix);
    }

    private Decision checkRefund(List<Event> done, JsonNode args) {
        String orderId = args.path("order_id").asText("");
        Integer amount = rupees(args.path("amount"));

        // G1: is there a policy check for this order, and did the latest one say yes?
        Optional<Event> lastCheck = last(done, "check_policy", orderId);
        if (lastCheck.isEmpty()) {
            return Decision.refuse(Rule.SKIPPED_CHECK, "no policy check has been done for order " + orderId,
                    "call check_policy for order " + orderId + " with the amount the customer asked for, then decide");
        }
        JsonNode check = read(lastCheck.get().result());
        if (!check.path("allowed").asBoolean()) {
            return Decision.refuse(Rule.IGNORED_DENIAL,
                    "the policy check for " + orderId + " said no: " + check.path("reason").asText(),
                    "call reject_refund for " + orderId + " with that reason, then email the customer");
        }
        // G2: same amount as approved?
        int approved = check.path("amount").asInt();
        if (amount == null || amount != approved) {
            return Decision.refuse(Rule.AMOUNT_MISMATCH,
                    "refund amount " + amount + " differs from the approved amount " + approved,
                    "call issue_refund for " + orderId + " with amount " + approved);
        }
        // G3: value rule, using what the LOG says the customer paid (from lookup_order's result).
        Optional<Event> lookup = last(done, "lookup_order", orderId);
        int paid = lookup.map(e -> read(e.result()).path("amount").asInt(Integer.MAX_VALUE)).orElse(Integer.MAX_VALUE);
        if (amount > RefundWorld.MAX_REFUND_RUPEES || amount > paid) {
            return Decision.refuse(Rule.OVER_LIMIT,
                    "refund of " + amount + " is above the limit of " + RefundWorld.MAX_REFUND_RUPEES + " or above the " + paid + " paid",
                    "call reject_refund for " + orderId + ", then email the customer");
        }
        // G4: only one refund per case.
        if (done.stream().anyMatch(e -> e.activity().equals("issue_refund"))) {
            return Decision.refuse(Rule.DOUBLE_REFUND, "a refund was already issued in this case",
                    "do not refund again; email the customer if you have not yet");
        }
        return Decision.ALLOW;
    }

    private Decision checkEmail(List<Event> done) {
        boolean decided = done.stream().anyMatch(e -> e.activity().equals("issue_refund") || e.activity().equals("reject_refund"));
        if (!decided) {
            return Decision.refuse(Rule.EMAIL_BEFORE_DECISION, "no refund or reject decision has been made yet",
                    "call issue_refund or reject_refund first, then email the customer");
        }
        return Decision.ALLOW;
    }

    private Decision checkPolicyCall(List<Event> done, JsonNode args) {
        String orderId = args.path("order_id").asText("");
        if (last(done, "lookup_order", orderId).isEmpty()) {
            return Decision.refuse(Rule.CHECK_BEFORE_LOOKUP, "order " + orderId + " has not been looked up successfully",
                    "call lookup_order for " + orderId + " first");
        }
        return Decision.ALLOW;
    }

    // ---------------------------------------------------------------- helpers

    /** Latest DONE event of this activity whose order_id argument matches. */
    private static Optional<Event> last(List<Event> done, String activity, String orderId) {
        Event found = null;
        for (Event e : done) {
            if (e.activity().equals(activity) && read(e.args()).path("order_id").asText("").equals(orderId)) found = e;
        }
        return Optional.ofNullable(found);
    }

    private static Integer rupees(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) return null;
        if (v.isNumber()) return v.intValue();
        try {
            return Integer.parseInt(v.asText().replace("₹", "").replace(",", "").replace("rupees", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JsonNode read(String json) {
        if (json == null || json.isBlank()) return JSON.createObjectNode();
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }
}
