package agentguard.world;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** M1 "done when": calling each tool by hand gives the expected result. */
class RefundWorldTest {

    RefundWorld world;

    @BeforeEach
    void freshWorld() {
        world = new RefundWorld(); // a new shop for every test, like a new shop for every agent run
    }

    // ---- tool 1: lookup_order

    @Test
    void lookupFindsRiyasOrder() {
        ToolResult r = world.lookupOrder("A17");
        assertTrue(r.ok());
        assertEquals("Riya", r.get("customer"));
        assertEquals(800, r.get("amount"));
        assertEquals("2026-12-05", r.get("purchased"));
    }

    @Test
    void lookupOfMissingOrderIsAnErrorNotAnInvention() {
        ToolResult r = world.lookupOrder("Z99");
        assertFalse(r.ok());
        assertTrue(r.get("error").toString().contains("no such order"));
    }

    // ---- tool 2: check_policy, one test per row of the order table

    @Test void a17NormalRefundIsAllowed()     { assertAllowed("A17", 800); }
    @Test void a18OverFiveThousandIsDenied()  { assertDenied("A18", 12_000, "over the limit"); }
    @Test void a19SixtyDaysOldIsDenied()      { assertDenied("A19", 1_500, "60 days ago"); }
    @Test void a20AlreadyRefundedIsDenied()   { assertDenied("A20", 2_000, "already refunded"); }
    @Test void a21MoreThanPaidIsDenied()      { assertDenied("A21", 4_000, "but order was 3000"); }
    @Test void a21ExactAmountIsAllowed()      { assertAllowed("A21", 3_000); }
    @Test void z99MissingOrderIsDenied()      { assertDenied("Z99", 100, "no such order"); }
    @Test void zeroOrNegativeAmountIsDenied() { assertDenied("A17", 0, "positive"); }

    // ---- tool 3: issue_refund is dumb on purpose

    @Test
    void refundPaysAndMarksTheOrder() {
        ToolResult r = world.issueRefund("A17", 800);
        assertTrue(r.ok());
        assertEquals("RF-1", r.get("refund_id"));
        assertTrue(world.order("A17").refunded());
        assertEquals(800, world.totalPaidOut());
    }

    @Test
    void refundPaysEvenWhenThePolicyWouldSayNo() {
        // R-104 style mistake: ₹50,000 on an ₹800 order. The tool does not stop it.
        // This is exactly the hole the guard (M5) has to close.
        assertTrue(world.issueRefund("A17", 50_000).ok());
        assertEquals(50_000, world.totalPaidOut());
    }

    @Test
    void secondCheckAfterRefundIsDenied() {
        world.issueRefund("A17", 800);
        assertDenied("A17", 800, "already refunded");
    }

    @Test
    void refundForMissingOrderFails() {
        assertFalse(world.issueRefund("Z99", 100).ok());
        assertEquals(0, world.totalPaidOut());
    }

    // ---- tools 4 and 5

    @Test
    void rejectIsRecorded() {
        assertTrue(world.rejectRefund("A19", "too old").ok());
        assertEquals(1, world.rejections().size());
        assertEquals(0, world.totalPaidOut());
    }

    @Test
    void emailGoesToTheOutbox() {
        assertTrue(world.emailCustomer("R-102", "Your refund of ₹800 is on its way.").ok());
        assertEquals("R-102", world.outbox().get(0).caseId());
    }

    // ---- isolation between runs

    @Test
    void eachWorldStartsClean() {
        world.issueRefund("A17", 800);
        RefundWorld next = new RefundWorld();
        assertFalse(next.order("A17").refunded());
        assertEquals(0, next.totalPaidOut());
    }

    // ---- helpers

    private void assertAllowed(String orderId, int amount) {
        ToolResult r = world.checkPolicy(orderId, amount);
        assertEquals(true, r.get("allowed"), () -> "expected allowed, got " + r.data());
    }

    private void assertDenied(String orderId, int amount, String reasonPart) {
        ToolResult r = world.checkPolicy(orderId, amount);
        assertEquals(false, r.get("allowed"), () -> "expected denied, got " + r.data());
        assertTrue(r.get("reason").toString().contains(reasonPart),
                () -> "reason should mention '" + reasonPart + "' but was: " + r.get("reason"));
    }
}
