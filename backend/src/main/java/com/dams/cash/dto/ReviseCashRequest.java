package com.dams.cash.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** rev 110 — the Cashier's correction of a submitted cash movement. */
@Getter
@Setter
@NoArgsConstructor
public class ReviseCashRequest {

    @NotBlank(message = "Say why you are changing it")
    @Size(max = 300, message = "Reason must be at most 300 characters")
    private String reason;

    @Valid
    @NotNull(message = "changes are required")
    private CashDocumentPatchRequest changes;
}
