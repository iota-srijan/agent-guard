package agentguard.log;

import java.time.Instant;

/**
 * One row of the event log = one thing that happened in one case.
 *
 * The three columns process mining needs: caseId, activity, timestamp.
 * The rest is for us: which request and experiment condition it belongs to, the exact order (seq),
 * whether the call really ran (status), and what went in and came out (args, result, as JSON).
 *
 * @param caseId    unique per agent RUN (the same request run 5 times = 5 cases), e.g. "no_guard/R-101/1"
 * @param requestId the customer request, e.g. "R-101"
 * @param condition the experiment setting, e.g. "no_guard" (M6 adds "block", "feedback", "human")
 * @param seq       1, 2, 3... within the case. Timestamps can tie; seq never does
 * @param status    DONE = ran fine, FAILED = ran but returned an error, REFUSED = the guard stopped it (M5)
 * @param resource  who did it: "agent" (the LLM chose it), "human" (the reviewer, M6) or "system" (our code)
 */
public record Event(String caseId, String requestId, String condition, int seq, String activity,
                    Instant timestamp, Status status, String resource, String args, String result) {

    public enum Status { DONE, FAILED, REFUSED }

    public static final String RECEIVE_REQUEST = "receive_request";
    public static final String AGENT = "agent", HUMAN = "human", SYSTEM = "system";
}
