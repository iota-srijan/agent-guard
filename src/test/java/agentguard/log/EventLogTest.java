package agentguard.log;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventLogTest {

    static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void seqCountsPerCase() {
        EventLog log = EventLog.inMemory("no_guard", FIXED);
        log.record("c1", "R-101", "receive_request", Event.Status.DONE, null, null);
        log.record("c2", "R-102", "receive_request", Event.Status.DONE, null, null);
        Event e = log.record("c1", "R-101", "lookup_order", Event.Status.DONE, "{}", "{}");
        assertEquals(2, e.seq(), "c2's events must not bump c1's counter");
        assertEquals("no_guard", e.condition());
    }

    @Test
    void traceAndHasDoneIgnoreFailedCalls() {
        EventLog log = EventLog.inMemory("no_guard", FIXED);
        log.record("c1", "R-1", "receive_request", Event.Status.DONE, null, null);
        log.record("c1", "R-1", "check_policy", Event.Status.FAILED, "{}", "{\"error\":\"missing amount\"}");
        log.record("c1", "R-1", "issue_refund", Event.Status.DONE, "{}", "{}");

        assertFalse(log.hasDone("c1", "check_policy"), "a failed check is not a check");
        assertTrue(log.hasDone("c1", "issue_refund"));
        assertEquals(List.of("receive_request", "issue_refund"), log.trace("c1"));
    }

    @Test
    void csvQuotesJsonCorrectly(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("events.csv");
        try (EventLog log = EventLog.toCsv(file, "no_guard")) {
            log.record("c1", "R-101", "email_customer", Event.Status.DONE,
                    "{\"case_id\":\"R-101\",\"message\":\"Hi Riya, done\"}", "{\"sent\":true}");
        }
        List<String> lines = Files.readAllLines(file);
        assertEquals(EventLog.HEADER, lines.get(0));
        assertTrue(lines.get(1).contains("\"{\"\"case_id\"\":\"\"R-101\"\",\"\"message\"\":\"\"Hi Riya, done\"\"}\""),
                "JSON quotes must be doubled and the cell wrapped in quotes: " + lines.get(1));
    }

    @Test
    void reopeningAFileAppendsWithoutASecondHeader(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("events.csv");
        try (EventLog log = EventLog.toCsv(file, "no_guard")) {
            log.record("c1", "R-1", "receive_request", Event.Status.DONE, null, null);
        }
        try (EventLog log = EventLog.toCsv(file, "no_guard")) {
            log.record("c2", "R-2", "receive_request", Event.Status.DONE, null, null);
        }
        List<String> lines = Files.readAllLines(file);
        assertEquals(3, lines.size());
        assertEquals(1, lines.stream().filter(l -> l.equals(EventLog.HEADER)).count());
    }

    @Test
    void cellLeavesPlainTextAlone() {
        assertEquals("lookup_order", EventLog.cell("lookup_order"));
        assertEquals("\"a,b\"", EventLog.cell("a,b"));
        assertEquals("", EventLog.cell(null));
    }
}
