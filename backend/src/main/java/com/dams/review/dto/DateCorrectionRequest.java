package com.dams.review.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Correct the transaction date of one line (or of a cash movement) on a reviewed document.
 * The reason is always required — the old date, new date and reason stay in the audit trail (rev 103).
 */
public record DateCorrectionRequest(
    @NotNull(message = "The corrected date is required")
    LocalDate newDate,

    @NotBlank(message = "A reason for the date correction is required")
    @Size(max = 300, message = "Keep the reason under 300 characters")
    String reason
) {
}
