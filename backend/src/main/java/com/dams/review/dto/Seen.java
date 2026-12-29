package com.dams.review.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * rev 110 — what the reviewer had on screen. If the Cashier changed the entry since (new submit time or a
 * different total), approving it is refused so nobody approves figures they never saw. Null fields are not checked.
 */
public record Seen(Instant submittedAt, BigDecimal amount) {
}
