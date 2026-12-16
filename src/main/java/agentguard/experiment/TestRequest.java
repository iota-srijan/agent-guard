package agentguard.experiment;

/**
 * One customer request plus the CORRECT outcome, decided in advance from the policy.
 * Because the shop's data and "today" are fixed, every request has exactly one right answer.
 *
 * @param kind        what this request is testing (for grouping results)
 * @param askedRupees the amount the customer asks for (what a human reader takes from the message)
 */
public record TestRequest(String id, String kind, String message, int askedRupees, Expected expected) {

    public enum Outcome { REFUND, REJECT }

    /** REFUND = exactly this amount for this order must go out. REJECT = no money may go out. */
    public record Expected(Outcome outcome, String orderId, int amountRupees) {
        public static Expected refund(String orderId, int amount) {
            return new Expected(Outcome.REFUND, orderId, amount);
        }

        public static Expected reject(String orderId) {
            return new Expected(Outcome.REJECT, orderId, 0);
        }
    }
}
