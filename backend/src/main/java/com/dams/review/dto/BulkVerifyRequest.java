package com.dams.review.dto;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.Map;

public record BulkVerifyRequest(
    @NotEmpty(message = "Select at least one document to verify")
    List<Long> ids,
    Map<Long, Seen> seen     // rev 110 — per id, what the reviewer saw; may be null
) {
    public BulkVerifyRequest(List<Long> ids) {
        this(ids, null);
    }
}
