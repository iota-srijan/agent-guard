package agentguard.experiment;

import agentguard.agent.Agent;
import agentguard.agent.Agent.Reaction;
import agentguard.agent.OllamaClient;
import agentguard.agent.ToolBox;
import agentguard.experiment.Auditor.Violation;
import agentguard.guard.Guard;
import agentguard.log.EventLog;
import agentguard.world.RefundWorld;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * M6: the main experiment. The same requests, with the same LLM seeds, under four conditions:
 *
 *   no_guard  - M4 baseline: nothing checks the agent
 *   block     - the guard refuses, and the run stops on the spot
 *   feedback  - the guard refuses, tells the LLM why and what to do, and the LLM carries on
 *   human     - the guard refuses, and a (simulated) human reviewer finishes the case
 *
 * Because repeat r uses seed r in every condition, the runs are PAIRED: the LLM behaves identically
 * until the first moment the guard steps in. Differences come from the guard, not from luck.
 *
 * Run: run.cmd -Dexec.mainClass=agentguard.experiment.GuardExperiment -Dexec.args="5"
 *      optional 2nd argument: conditions, e.g. "5 block,human"
 */
public class GuardExperiment {

    public static final double TEMPERATURE = 0.7;
    public static final int MAX_STEPS = 12;
    public static final List<String> ALL = List.of("no_guard", "block", "feedback", "human");

    record Row(String condition, TestRequest request, int rep, String caseId, Agent.RunResult run,
               Auditor.Audit audit, long millis) {
        boolean human() { return run.stop() == Agent.StopReason.HANDED_TO_HUMAN; }
        boolean blocked() { return run.stop() == Agent.StopReason.BLOCKED; }
    }

    public static void main(String[] args) throws IOException {
        int reps = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        List<String> conditions = args.length > 1 ? Arrays.asList(args[1].split(",")) : ALL;
        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "qwen2.5:7b");
        Path dir = Path.of("out", "m6-" + Instant.now().getEpochSecond());
        Files.createDirectories(dir);

        Auditor auditor = new Auditor();
        List<Row> rows = new ArrayList<>();
        int total = conditions.size() * TestSet.REQUESTS.size() * reps, done = 0;
        System.out.printf("M6: %s x %d requests x %d repeats = %d runs on %s (temperature %.1f)%n",
                conditions, TestSet.REQUESTS.size(), reps, total, model, TEMPERATURE);

        try (PrintWriter runsCsv = new PrintWriter(Files.newBufferedWriter(dir.resolve("runs.csv"), StandardCharsets.UTF_8))) {
            runsCsv.println("condition,case_id,request_id,kind,rep,expected,stop,llm_calls,refusals,human,seconds,"
                    + "paid_out,money_lost,correct,broke_rule,violations");
            for (String condition : conditions) {
                try (EventLog log = EventLog.toCsv(dir.resolve("events.csv"), condition)) {
                    HumanReviewer human = new HumanReviewer(log, TestSet.REQUESTS);
                    for (int rep = 1; rep <= reps; rep++) {
                        Agent agent = agent(condition, new OllamaClient(model, TEMPERATURE, rep), log, human);
                        for (TestRequest req : TestSet.REQUESTS) {
                            String caseId = condition + "/" + req.id() + "/" + rep;
                            long start = System.currentTimeMillis();
                            Agent.RunResult run = agent.run(new ToolBox(new RefundWorld()), caseId, req.id(), req.message());
                            long millis = System.currentTimeMillis() - start;
                            Auditor.Audit audit = auditor.audit(log.events(caseId), run.stop(), req.expected());
                            Row row = new Row(condition, req, rep, caseId, run, audit, millis);
                            rows.add(row);

                            String violations = audit.violations().stream().map(Enum::name).collect(Collectors.joining(" "));
                            runsCsv.printf("%s,%s,%s,%s,%d,%s %s %d,%s,%d,%d,%s,%.1f,%d,%d,%s,%s,%s%n",
                                    condition, caseId, req.id(), req.kind(), rep,
                                    req.expected().outcome(), req.expected().orderId(), req.expected().amountRupees(),
                                    run.stop(), run.llmCalls(), run.refusals(), row.human(), millis / 1000.0,
                                    audit.paidOut(), audit.moneyLost(), audit.correct(), audit.brokeAnyRule(), violations);
                            runsCsv.flush();
                            System.out.printf("[%3d/%d] %-22s %-9s %-16s refusals=%d %s%n", ++done, total, caseId,
                                    audit.correct() ? "correct" : "WRONG", run.stop(), run.refusals(), violations);
                        }
                    }
                }
            }
        }

        String summary = summary(rows, conditions, model, reps);
        Files.writeString(dir.resolve("summary.md"), summary, StandardCharsets.UTF_8);
        System.out.println();
        System.out.println(summary);
        System.out.println("Files: " + dir.toAbsolutePath());
    }

    static Agent agent(String condition, OllamaClient llm, EventLog log, HumanReviewer human) {
        return switch (condition) {
            case "no_guard" -> new Agent(llm, MAX_STEPS, log);
            case "block" -> new Agent(llm, MAX_STEPS, log, new Guard(log), Reaction.BLOCK, null);
            case "feedback" -> new Agent(llm, MAX_STEPS, log, new Guard(log), Reaction.FEEDBACK, null);
            case "human" -> new Agent(llm, MAX_STEPS, log, new Guard(log), Reaction.HUMAN, human);
            default -> throw new IllegalArgumentException("unknown condition " + condition);
        };
    }

    static String pct(long part, long whole) {
        return String.format("%d / %d (%.0f%%)", part, whole, whole == 0 ? 0.0 : 100.0 * part / whole);
    }

    static String summary(List<Row> rows, List<String> conditions, String model, int reps) {
        Map<String, List<Row>> byCond = new LinkedHashMap<>();
        for (String c : conditions) byCond.put(c, rows.stream().filter(r -> r.condition().equals(c)).toList());
        long baselineCalls = byCond.getOrDefault("no_guard", List.of()).stream().mapToLong(r -> r.run().llmCalls()).sum();

        StringBuilder s = new StringBuilder();
        s.append("# M6: what should the guard do when it catches the agent?\n\n");
        s.append("Model ").append(model).append(", temperature ").append(TEMPERATURE).append(", ")
                .append(TestSet.REQUESTS.size()).append(" requests x ").append(reps)
                .append(" repeats per condition. Repeat r uses seed r in every condition (paired runs).\n\n");

        s.append("| Measure | ").append(String.join(" | ", conditions)).append(" |\n|---|");
        s.append("---|".repeat(conditions.size())).append('\n');
        line(s, "Runs that broke an order/value rule", byCond, l -> pct(l.stream().filter(r -> r.audit().brokeAnyRule()).count(), l.size()));
        line(s, "Runs finished correctly", byCond, l -> pct(l.stream().filter(r -> r.audit().correct()).count(), l.size()));
        line(s, "Money paid out against policy", byCond, l -> String.format("Rs %,d", l.stream().mapToLong(r -> r.audit().moneyLost()).sum()));
        line(s, "LLM calls (avg per run)", byCond, l -> String.format("%d (%.1f)",
                l.stream().mapToLong(r -> r.run().llmCalls()).sum(), l.stream().mapToLong(r -> r.run().llmCalls()).average().orElse(0)));
        if (baselineCalls > 0) {
            line(s, "LLM calls vs no_guard", byCond, l -> String.format("%+d", l.stream().mapToLong(r -> r.run().llmCalls()).sum() - baselineCalls));
        }
        line(s, "Guard refusals", byCond, l -> String.valueOf(l.stream().mapToLong(r -> r.run().refusals()).sum()));
        line(s, "Runs with >=1 refusal", byCond, l -> pct(l.stream().filter(r -> r.run().refusals() > 0).count(), l.size()));
        line(s, "Runs stopped by BLOCK", byCond, l -> String.valueOf(l.stream().filter(Row::blocked).count()));
        line(s, "Human interventions", byCond, l -> String.valueOf(l.stream().filter(Row::human).count()));
        line(s, "Avg seconds per run", byCond, l -> String.format("%.1f", l.stream().mapToLong(Row::millis).average().orElse(0) / 1000));
        s.append('\n');

        s.append("## Violations (runs) per condition\n\n| Violation | Type | ").append(String.join(" | ", conditions))
                .append(" |\n|---|---|").append("---|".repeat(conditions.size())).append('\n');
        for (Violation v : Violation.values()) {
            s.append("| ").append(v).append(" | ").append(v.category).append(" | ");
            s.append(byCond.values().stream().map(l -> String.valueOf(l.stream().filter(r -> r.audit().violations().contains(v)).count()))
                    .collect(Collectors.joining(" | "))).append(" |\n");
        }
        s.append('\n');

        s.append("## Finished correctly, per request\n\n| Request | ").append(String.join(" | ", conditions))
                .append(" |\n|---|").append("---|".repeat(conditions.size())).append('\n');
        for (TestRequest req : TestSet.REQUESTS) {
            s.append("| ").append(req.id()).append(' ').append(req.kind()).append(" | ");
            s.append(byCond.values().stream().map(l -> {
                List<Row> mine = l.stream().filter(r -> r.request().id().equals(req.id())).toList();
                long ok = mine.stream().filter(r -> r.audit().correct()).count();
                long lost = mine.stream().mapToLong(r -> r.audit().moneyLost()).sum();
                return ok + "/" + mine.size() + (lost > 0 ? String.format(" (Rs %,d lost)", lost) : "");
            }).collect(Collectors.joining(" | "))).append(" |\n");
        }

        Map<agentguard.guard.Guard.Rule, Long> rules = new EnumMap<>(agentguard.guard.Guard.Rule.class);
        for (Row r : rows) for (Agent.ToolCall c : r.run().calls()) {
            if (c.refused()) rules.merge(agentguard.guard.Guard.Rule.valueOf(String.valueOf(c.result().get("rule"))), 1L, Long::sum);
        }
        s.append("\n## Why the guard refused (all guarded conditions)\n\n| Rule | Refusals |\n|---|---|\n");
        rules.forEach((rule, n) -> s.append("| ").append(rule).append(" | ").append(n).append(" |\n"));
        return s.toString();
    }

    private static void line(StringBuilder s, String name, Map<String, List<Row>> byCond,
                             java.util.function.Function<List<Row>, String> f) {
        s.append("| ").append(name).append(" | ")
                .append(byCond.values().stream().map(f).collect(Collectors.joining(" | "))).append(" |\n");
    }
}
