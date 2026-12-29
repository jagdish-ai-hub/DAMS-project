package com.dams.expense.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/** rev 110 — the Cashier's correction of a submitted expense, saved in one step. */
@Getter
@Setter
@NoArgsConstructor
public class ReviseExpenseRequest {

    @NotBlank(message = "Say why you are changing it")
    @Size(max = 300, message = "Reason must be at most 300 characters")
    private String reason;

    /** The header fields on the form; null leaves them alone. */
    @Valid
    private ExpensePatchRequest header;

    /** Changed existing lines (with their lineNo) and new ones (lineNo null). Untouched ones may be left out. */
    @Valid
    private List<Line> lines = new ArrayList<>();

    private List<Integer> removedLineNos = new ArrayList<>();

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Line extends ExpenseLineInput {
        private Integer lineNo;
    }
}
