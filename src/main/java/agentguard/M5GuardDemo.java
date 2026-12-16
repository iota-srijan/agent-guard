package agentguard;

import agentguard.agent.Agent;
import agentguard.agent.OllamaClient;
import agentguard.agent.ToolBox;
import agentguard.experiment.Auditor;
import agentguard.experiment.TestRequest;
import agentguard.experiment.TestSet;
import agentguard.guard.Guard;
import agentguard.log.EventLog;
import agentguard.world.RefundWorld;

import java.util.List;

/**
 * M5 demo: the same requests and the same LLM settings as M4 repeat 1, but WITH the guard.
 * Shows each refused call live.
 *
 * Run: run.cmd -Dexec.mainClass=agentguard.M5GuardDemo
 */
public class M5GuardDemo {

    public static void main(String[] args) {
        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "qwen2.5:7b");
        List<String> ids = List.of("R-101", "R-102", "R-109");
        EventLog log = EventLog.inMemory("guard_feedback");
        Agent agent = new Agent(new OllamaClient(model, 0.7, 1), 12, log, new Guard(log));
        Auditor auditor = new Auditor();

        for (TestRequest req : TestSet.REQUESTS.stream().filter(r -> ids.contains(r.id())).toList()) {
            RefundWorld world = new RefundWorld();
            String caseId = "guard/" + req.id() + "/1";
            Agent.RunResult run = agent.run(new ToolBox(world), caseId, req.id(), req.message());
            Auditor.Audit audit = auditor.audit(log.events(caseId), run.stop(), req.expected());

            System.out.println("=== " + req.id() + " (" + req.kind() + ")");
            System.out.println("Customer: " + req.message());
            for (Agent.ToolCall c : run.calls()) {
                System.out.printf("  %-8s %-15s %s%n", c.refused() ? "REFUSED" : "ran", c.tool(), c.args());
                if (c.refused()) System.out.println("           guard: " + c.result().get("rule") + " - " + c.result().get("reason"));
            }
            System.out.println("  trace (what really ran): " + log.trace(caseId));
            System.out.println("  paid out Rs " + world.totalPaidOut() + ", refusals " + run.refusals()
                    + ", LLM calls " + run.llmCalls() + ", stop " + run.stop()
                    + ", correct " + audit.correct() + ", violations " + audit.violations());
            System.out.println();
        }
    }
}
