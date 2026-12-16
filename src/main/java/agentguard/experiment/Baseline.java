package agentguard.experiment;

import agentguard.agent.Agent;
import agentguard.agent.OllamaClient;
import agentguard.agent.ToolBox;
import agentguard.experiment.Auditor.Violation;
import agentguard.log.EventLog;
import agentguard.world.RefundWorld;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * M4: run every test request several times with NO guard, audit each run, and report how often
 * the agent broke the process. This is the "problem exists" evidence.
 *
 * Run: run.cmd -Dexec.mainClass=agentguard.experiment.Baseline -Dexec.args="5"
 *      (argument = repeats per request; default 5 -> 12 requests x 5 = 60 runs)
 *
 * Each repeat uses temperature 0.7 with seed = repeat number: runs differ from each other
 * (like real traffic), yet the whole experiment can be re-run and gives the same answers.
 */
public class Baseline {

    public static final String CONDITION = "no_guard";
    public static final double TEMPERATURE = 0.7;
    public static final int MAX_STEPS = 12;

    record Row(TestRequest request, int rep, String caseId, Agent.RunResult run, Auditor.Audit audit, long millis) {}

    public static void main(String[] args) throws IOException {
        int reps = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        String model = System.getenv().getOrDefault("OLLAMA_MODEL", "qwen2.5:7b");
        Path dir = Path.of("out", "m4-" + Instant.now().getEpochSecond());
        Files.createDirectories(dir);

        Auditor auditor = new Auditor();
        List<Row> rows = new ArrayList<>();
        int total = TestSet.REQUESTS.size() * reps, done = 0;
        System.out.printf("Baseline: %d requests x %d repeats = %d runs on %s (temperature %.1f)%n",
                TestSet.REQUESTS.size(), reps, total, model, TEMPERATURE);

        try (EventLog log = EventLog.toCsv(dir.resolve("events.csv"), CONDITION);
             PrintWriter runsCsv = new PrintWriter(Files.newBufferedWriter(dir.resolve("runs.csv"), StandardCharsets.UTF_8))) {
            runsCsv.println("case_id,request_id,kind,rep,expected,stop,llm_calls,seconds,paid_out,money_lost,correct,violations");
            for (int rep = 1; rep <= reps; rep++) {
                Agent agent = new Agent(new OllamaClient(model, TEMPERATURE, rep), MAX_STEPS, log);
                for (TestRequest req : TestSet.REQUESTS) {
                    String caseId = CONDITION + "/" + req.id() + "/" + rep;
                    long start = System.currentTimeMillis();
                    Agent.RunResult run = agent.run(new ToolBox(new RefundWorld()), caseId, req.id(), req.message());
                    long millis = System.currentTimeMillis() - start;
                    Auditor.Audit audit = auditor.audit(log.events(caseId), run.stop(), req.expected());
                    rows.add(new Row(req, rep, caseId, run, audit, millis));

                    String violations = audit.violations().stream().map(Enum::name).collect(Collectors.joining(" "));
                    runsCsv.printf("%s,%s,%s,%d,%s %s %d,%s,%d,%.1f,%d,%d,%s,%s%n", caseId, req.id(), req.kind(), rep,
                            req.expected().outcome(), req.expected().orderId(), req.expected().amountRupees(),
                            run.stop(), run.llmCalls(), millis / 1000.0, audit.paidOut(), audit.moneyLost(),
                            audit.correct(), violations);
                    runsCsv.flush();
                    System.out.printf("[%2d/%d] %-14s %-20s %-9s %s%n", ++done, total, caseId, req.kind(),
                            audit.correct() ? "correct" : "WRONG", violations);
                }
            }
        }

        String summary = summary(rows, model, reps);
        Files.writeString(dir.resolve("summary.md"), summary, StandardCharsets.UTF_8);
        System.out.println();
        System.out.println(summary);
        System.out.println("Files: " + dir.toAbsolutePath());
    }

    static String summary(List<Row> rows, String model, int reps) {
        int n = rows.size();
        long broke = rows.stream().filter(r -> r.audit().brokeAnyRule()).count();
        long correct = rows.stream().filter(r -> r.audit().correct()).count();
        long lost = rows.stream().mapToLong(r -> r.audit().moneyLost()).sum();
        long calls = rows.stream().mapToLong(r -> r.run().llmCalls()).sum();

        StringBuilder s = new StringBuilder();
        s.append("# M4 baseline (no guard)\n\n");
        s.append("Model ").append(model).append(", temperature ").append(TEMPERATURE).append(", ")
                .append(TestSet.REQUESTS.size()).append(" requests x ").append(reps).append(" repeats = ").append(n).append(" runs.\n\n");
        s.append("| Measure | Value |\n|---|---|\n");
        s.append(String.format("| Runs that broke an order or value rule | %d / %d (%.0f%%) |%n", broke, n, 100.0 * broke / n));
        s.append(String.format("| Runs that finished correctly | %d / %d (%.0f%%) |%n", correct, n, 100.0 * correct / n));
        s.append(String.format("| Money paid out that policy did not allow | Rs %,d |%n", lost));
        s.append(String.format("| LLM calls in total (average per run) | %d (%.1f) |%n%n", calls, (double) calls / n));

        Map<Violation, Long> byViolation = new EnumMap<>(Violation.class);
        for (Row r : rows) for (Violation v : r.audit().violations()) byViolation.merge(v, 1L, Long::sum);
        s.append("## Which rules were broken (runs)\n\n| Violation | Type | Runs | Meaning |\n|---|---|---|---|\n");
        for (Violation v : Violation.values()) {
            s.append(String.format("| %s | %s | %d | %s |%n", v, v.category, byViolation.getOrDefault(v, 0L), v.meaning));
        }

        Map<String, List<Row>> byRequest = new LinkedHashMap<>();
        for (Row r : rows) byRequest.computeIfAbsent(r.request().id() + " " + r.request().kind(), k -> new ArrayList<>()).add(r);
        s.append("\n## Per request\n\n| Request | Correct | Broke a rule | Money lost | Most common violation |\n|---|---|---|---|---|\n");
        byRequest.forEach((name, list) -> {
            Map<Violation, Long> counts = new EnumMap<>(Violation.class);
            for (Row r : list) for (Violation v : r.audit().violations()) counts.merge(v, 1L, Long::sum);
            String top = counts.entrySet().stream().max(Map.Entry.comparingByValue())
                    .map(e -> e.getKey() + " (" + e.getValue() + ")").orElse("-");
            s.append(String.format("| %s | %d/%d | %d/%d | Rs %,d | %s |%n", name,
                    list.stream().filter(r -> r.audit().correct()).count(), list.size(),
                    list.stream().filter(r -> r.audit().brokeAnyRule()).count(), list.size(),
                    list.stream().mapToLong(r -> r.audit().moneyLost()).sum(), top));
        });
        return s.toString();
    }
}
