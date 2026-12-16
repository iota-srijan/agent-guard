package agentguard.world;

import java.time.LocalDate;

/** One order in the shop's database. Records are immutable: "refund it" makes a new copy. */
public record Order(String id, String customer, int amountRupees, LocalDate purchased, boolean refunded) {

    Order markRefunded() {
        return new Order(id, customer, amountRupees, purchased, true);
    }
}
