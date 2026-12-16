package agentguard.log;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The event log. Written ONLY by our Java code, never by the LLM, so it is the trustworthy record
 * the guard (M5) will read.
 *
 * It keeps every event in memory (for the guard to query, fast) and, if given a file, also appends
 * each event to a CSV immediately (for pm4py later). Each row is flushed at once, so a crash
 * half-way through an experiment still leaves a usable file.
 */
public class EventLog implements AutoCloseable {

    public static final String HEADER = "case_id,request_id,condition,seq,activity,timestamp,status,resource,args,result";

    private final String condition;
    private final Clock clock;
    private final BufferedWriter csv; // null = memory only
    private final List<Event> events = new ArrayList<>();
    private final Map<String, Integer> nextSeq = new HashMap<>();

    private EventLog(String condition, Clock clock, BufferedWriter csv) {
        this.condition = condition;
        this.clock = clock;
        this.csv = csv;
    }

    /** Memory only (tests, quick runs). */
    public static EventLog inMemory(String condition) {
        return new EventLog(condition, Clock.systemUTC(), null);
    }

    public static EventLog inMemory(String condition, Clock clock) {
        return new EventLog(condition, clock, null);
    }

    /** Memory + CSV file. A new file gets the header; an existing file is appended to. */
    public static EventLog toCsv(Path file, String condition) {
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            boolean fresh = !Files.exists(file) || Files.size(file) == 0;
            BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (fresh) {
                w.write(HEADER);
                w.newLine();
                w.flush();
            }
            return new EventLog(condition, Clock.systemUTC(), w);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open event log " + file, e);
        }
    }

    public String condition() {
        return condition;
    }

    /** Write one event done by the agent. Returns it so callers can see the seq/timestamp it got. */
    public Event record(String caseId, String requestId, String activity,
                        Event.Status status, String argsJson, String resultJson) {
        return record(caseId, requestId, activity, status, Event.AGENT, argsJson, resultJson);
    }

    /** Write one event, saying who did it (agent / human / system). */
    public synchronized Event record(String caseId, String requestId, String activity, Event.Status status,
                                     String resource, String argsJson, String resultJson) {
        int seq = nextSeq.merge(caseId, 1, Integer::sum);
        Event e = new Event(caseId, requestId, condition, seq, activity, clock.instant(), status, resource,
                argsJson == null ? "" : argsJson, resultJson == null ? "" : resultJson);
        events.add(e);
        if (csv != null) writeRow(e);
        return e;
    }

    // ---------------------------------------------------------------- queries (the guard will use these)

    public synchronized List<Event> events(String caseId) {
        return events.stream().filter(e -> e.caseId().equals(caseId)).toList();
    }

    public synchronized List<Event> all() {
        return List.copyOf(events);
    }

    /** Did this activity really run successfully in this case? FAILED and REFUSED attempts do not count. */
    public synchronized boolean hasDone(String caseId, String activity) {
        return events.stream().anyMatch(e -> e.caseId().equals(caseId)
                && e.activity().equals(activity) && e.status() == Event.Status.DONE);
    }

    /** The activities that ran successfully, in order. This is the "trace" process mining talks about. */
    public synchronized List<String> trace(String caseId) {
        return events(caseId).stream().filter(e -> e.status() == Event.Status.DONE).map(Event::activity).toList();
    }

    // ---------------------------------------------------------------- CSV

    private void writeRow(Event e) {
        try {
            csv.write(String.join(",",
                    cell(e.caseId()), cell(e.requestId()), cell(e.condition()), String.valueOf(e.seq()),
                    cell(e.activity()), e.timestamp().toString(), e.status().name(), cell(e.resource()),
                    cell(e.args()), cell(e.result())));
            csv.newLine();
            csv.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot write event log", ex);
        }
    }

    /** Standard CSV quoting: wrap in quotes if needed, and double any quote inside. JSON is full of both. */
    static String cell(String value) {
        if (value == null) return "";
        boolean needsQuotes = value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r");
        return needsQuotes ? "\"" + value.replace("\"", "\"\"") + "\"" : value;
    }

    @Override
    public void close() {
        if (csv == null) return;
        try {
            csv.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
