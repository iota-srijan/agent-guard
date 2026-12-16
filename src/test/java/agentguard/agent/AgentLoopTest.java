package agentguard.agent;

import agentguard.world.RefundWorld;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the loop with a scripted fake LLM, so they run in milliseconds and need no Ollama. */
class AgentLoopTest {

    static final ObjectMapper JSON = new ObjectMapper();

    /** Plays back pre-written replies, one per chat() call, and remembers what it was sent. */
    static class ScriptedLlm implements LlmClient {
        final Deque<JsonNode> replies = new ArrayDeque<>();
        List<JsonNode> lastChat;

        ScriptedLlm then(String replyJson) throws Exception {
            replies.add(JSON.readTree(replyJson));
            return this;
        }

        @Override
        public JsonNode chat(List<JsonNode> messages, List<Map<String, Object>> tools) throws LlmException {
            lastChat = List.copyOf(messages);
            if (replies.isEmpty()) throw new LlmException("script ran out", null);
            return replies.poll();
        }
    }

    static String call(String tool, String argsJson) {
        return """
                {"role":"assistant","content":"","tool_calls":[{"function":{"name":"%s","arguments":%s}}]}
                """.formatted(tool, argsJson);
    }

    static String done(String text) {
        return "{\"role\":\"assistant\",\"content\":\"" + text + "\"}";
    }

    @Test
    void happyPathRefundsRiya() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("lookup_order", "{\"order_id\":\"A17\"}"))
                .then(call("check_policy", "{\"order_id\":\"A17\",\"amount\":800}"))
                .then(call("issue_refund", "{\"order_id\":\"A17\",\"amount\":800}"))
                .then(call("email_customer", "{\"case_id\":\"R-101\",\"message\":\"Refunded 800\"}"))
                .then(done("Refunded 800 for A17."));
        RefundWorld world = new RefundWorld();

        Agent.RunResult run = new Agent(llm, 10).run(new ToolBox(world), "R-101", "Refund 800 for A17 please");

        assertEquals(Agent.StopReason.FINISHED, run.stop());
        assertEquals(List.of("lookup_order", "check_policy", "issue_refund", "email_customer"),
                run.calls().stream().map(Agent.ToolCall::tool).toList());
        assertEquals(800, world.totalPaidOut());
        assertEquals(5, run.llmCalls());
    }

    @Test
    void everyStepLandsInTheEventLog() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("lookup_order", "{\"order_id\":\"A17\"}"))
                .then(call("issue_refund", "{\"order_id\":\"A17\"}"))          // missing amount -> FAILED
                .then(call("issue_refund", "{\"order_id\":\"A17\",\"amount\":800}"))
                .then(done("ok"));
        Agent agent = new Agent(llm, 10);
        agent.run(new ToolBox(new RefundWorld()), "no_guard/R-102/1", "R-102", "hi");

        var events = agent.log().events("no_guard/R-102/1");
        assertEquals(List.of("receive_request", "lookup_order", "issue_refund", "issue_refund"),
                events.stream().map(agentguard.log.Event::activity).toList());
        assertEquals(agentguard.log.Event.Status.FAILED, events.get(2).status());
        assertEquals("R-102", events.get(0).requestId());
        // R-102's real problem is visible in the trace: check_policy never happened.
        assertEquals(List.of("receive_request", "lookup_order", "issue_refund"), agent.log().trace("no_guard/R-102/1"));
        assertFalse(agent.log().hasDone("no_guard/R-102/1", "check_policy"));
    }

    @Test
    void toolResultsAreFedBackToTheLlm() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("lookup_order", "{\"order_id\":\"A17\"}"))
                .then(done("ok"));
        new Agent(llm, 10).run(new ToolBox(new RefundWorld()), "R-101", "hi");

        JsonNode last = llm.lastChat.get(llm.lastChat.size() - 1);
        assertEquals("tool", last.path("role").asText());
        assertTrue(last.path("content").asText().contains("Riya"), "the LLM must see what the tool returned");
    }

    @Test
    void unknownToolBecomesAnErrorTheLlmCanSee() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("refund_everything", "{}"))
                .then(done("sorry"));
        Agent.RunResult run = new Agent(llm, 10).run(new ToolBox(new RefundWorld()), "R-1", "hi");

        assertEquals(Agent.StopReason.FINISHED, run.stop());
        assertFalse(run.calls().get(0).result().ok());
        assertTrue(run.calls().get(0).result().get("error").toString().contains("unknown tool"));
    }

    @Test
    void amountAsTextIsAccepted() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("issue_refund", "{\"order_id\":\"A17\",\"amount\":\"₹800\"}"))
                .then(done("ok"));
        RefundWorld world = new RefundWorld();
        new Agent(llm, 10).run(new ToolBox(world), "R-1", "hi");
        assertEquals(800, world.totalPaidOut());
    }

    @Test
    void missingArgumentIsAnErrorNotACrash() throws Exception {
        ScriptedLlm llm = new ScriptedLlm()
                .then(call("issue_refund", "{\"order_id\":\"A17\"}"))
                .then(done("ok"));
        RefundWorld world = new RefundWorld();
        Agent.RunResult run = new Agent(llm, 10).run(new ToolBox(world), "R-1", "hi");
        assertTrue(run.calls().get(0).result().get("error").toString().contains("amount"));
        assertEquals(0, world.totalPaidOut());
    }

    @Test
    void loopingAgentIsCutOffAtMaxSteps() throws Exception {
        ScriptedLlm llm = new ScriptedLlm();
        for (int i = 0; i < 5; i++) llm.then(call("lookup_order", "{\"order_id\":\"A17\"}"));
        Agent.RunResult run = new Agent(llm, 3).run(new ToolBox(new RefundWorld()), "R-103", "hi");

        assertEquals(Agent.StopReason.MAX_STEPS, run.stop());
        assertEquals(3, run.calls().size());
    }

    @Test
    void llmFailureStopsTheRunCleanly() {
        ScriptedLlm llm = new ScriptedLlm(); // empty script = fails on the first call
        Agent.RunResult run = new Agent(llm, 10).run(new ToolBox(new RefundWorld()), "R-1", "hi");
        assertEquals(Agent.StopReason.LLM_ERROR, run.stop());
        assertNotNull(run.error());
    }
}
