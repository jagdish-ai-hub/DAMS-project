package com.dams.spareparts.dto;

import com.dams.spareparts.entity.ImportMode;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.entity.PartQuality;
import com.dams.spareparts.entity.PartType;
import com.dams.spareparts.entity.TransferStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request and response shapes of the Spare Parts API, kept in one place so the contract reads top to bottom. */
public final class SparePartsDtos {

    private SparePartsDtos() {
    }

    // --- access ---

    public record BranchInfo(Long id, String code, String name) {
    }

    /**
     * What the signed-in user may do with the module. {@code enabled=false} means the module is off for
     * the organization (or the caller is a Super Admin) and the shell must show nothing.
     */
    public record AccessInfo(boolean enabled, boolean canView, boolean canSeeDashboard, boolean owner,
                             String role, List<Long> actBranchIds, List<String> permissions,
                             List<BranchInfo> branches) {
    }

    // --- stock ---

    /** One stock line of a part at a branch: its type and quality, quantity and bin. */
    public record StockCell(Long branchId, int quantity, String bin, PartType partType, PartQuality quality) {
    }

    /** {@code earlierCodes}: IDs this part carried before (oldest first), searchable like the current one. */
    public record StockRow(Long partId, String partCode, String description, BigDecimal unitPrice,
                           List<StockCell> cells, int totalQuantity, int inTransit, BigDecimal totalValue,
                           List<String> earlierCodes, int floatOut) {
    }

    public record StockPage(List<StockRow> rows, boolean truncated) {
    }

    // --- Excel upload ---

    /** One row as typed in the file (or sent back by the preview). Numbers stay text until validated. */
    public record ImportRowIn(Integer rowNumber, String branchCode, String partCode, String description,
                              String bin, String quantity, String unitPrice, String billedQty, String jobCard,
                              String partType, String quality) {
    }

    /** One row as validated: what it would do, or why it cannot be posted. */
    public record ImportRowOut(int rowNumber, String branchCode, String partCode, String description,
                               String bin, String quantity, String unitPrice, String billedQty, String jobCard,
                               String partType, String quality,
                               Integer currentQty, Integer resultQty, boolean newPart, String error) {
    }

    public record ImportPreview(String fileName, ImportMode mode, List<ImportRowOut> rows,
                                int total, int ok, int errors, int newParts) {
    }

    public record ImportConfirm(@NotBlank @Size(max = 255) String fileName, @NotNull ImportMode mode,
                                @NotNull List<ImportRowIn> rows) {
    }

    public record ImportResult(Long importId, int posted, int rejected, int newParts,
                               List<ImportRowOut> rejectedRows) {
    }

    // --- single-part actions ---

    public record AddPartRequest(@NotNull Long branchId, @NotBlank @Size(max = 40) String partCode,
                                 @NotBlank @Size(max = 255) String description, @Size(max = 60) String bin,
                                 BigDecimal unitPrice, @NotNull @PositiveOrZero Integer quantity,
                                 PartType partType, PartQuality quality) {
    }

    public record CorrectRequest(@NotNull Long branchId, @NotNull Long partId,
                                 @NotNull @PositiveOrZero Integer newQuantity,
                                 @NotBlank @Size(max = 500) String reason,
                                 PartType partType, PartQuality quality) {
    }

    public record BillRequest(@NotNull Long branchId, @NotNull Long partId, @NotNull @Positive Integer quantity,
                              @NotBlank @Size(max = 40) String jobCardNo, @Size(max = 20) String vehicleNo,
                              @Size(max = 500) String note, PartType partType, PartQuality quality) {
    }

    /** The outcome of add / correct / bill: the part, the branch quantity now, and the ledger row (null when nothing moved). */
    public record ActionResult(Long partId, int quantityAfter, Long movementId) {
    }

    // --- ledger ---

    public record MovementRow(Long id, Instant createdAt, Long branchId, String branchCode, Long partId,
                              String partCode, String description, MovementType type, int qtyChange, int qtyAfter,
                              String reference, String vehicleNo, String note, String userName, String actingRole,
                              PartType partType, PartQuality quality) {
    }

    // --- branch requests ---

    public record TransferCreate(@NotNull Long fromBranchId, @NotNull Long toBranchId, @NotNull Long partId,
                                 @NotNull @Positive Integer quantity, @Size(max = 40) String jobCardNo,
                                 @Size(max = 500) String note, PartType partType, PartQuality quality) {
    }

    /** Quantity is optional: leave it out to send everything that was asked for. */
    public record TransferSend(@Positive Integer quantity) {
    }

    public record TransferReason(@NotBlank @Size(max = 500) String reason) {
    }

    /**
     * A request plus what the caller may do with it right now, so the screen never re-derives the rules.
     * {@code transportTotal}: sum of un-voided cost lines. {@code qtyUsed}: units already used on job cards from this request.
     */
    public record TransferRow(Long id, String requestNo, TransferStatus status,
                              Long fromBranchId, String fromBranchCode, Long toBranchId, String toBranchCode,
                              Long partId, String partCode, String description, int qtyRequested, Integer qtySent,
                              String jobCardNo, String note, String declineReason,
                              String requestedByName, Instant requestedAt, String sentByName, Instant sentAt,
                              String receivedByName, Instant receivedAt,
                              boolean canSend, boolean canReceive, boolean canDecline, boolean canCancel,
                              List<String> partEarlierCodes, BigDecimal transportTotal, int qtyUsed,
                              boolean canEdit, boolean canEditAll, boolean canUse, boolean canAddCost,
                              PartType partType, PartQuality quality) {
    }

    /**
     * Edit a request. Quantity, supplying branch and job card change only while REQUESTED (by the requesting branch);
     * the note until it is received. The part can never be edited. A null quantity / supplying branch means "unchanged";
     * the job card and note are replaced as sent (blank clears them).
     */
    public record TransferEdit(@Positive Integer quantity, Long fromBranchId, @Size(max = 40) String jobCardNo,
                               @Size(max = 500) String note) {
    }

    public record TransferCostCreate(@NotNull java.time.LocalDate costDate, @NotNull @Positive BigDecimal amount,
                                     @Size(max = 120) String carrier, @Size(max = 500) String note) {
    }

    /** Use received units on a job card from the request. Blank job card = the one typed on the request. */
    public record TransferUse(@NotNull @Positive Integer quantity, @Size(max = 40) String jobCardNo,
                              @Size(max = 20) String vehicleNo, @Size(max = 500) String note) {
    }

    public record TransferCostRow(Long id, java.time.LocalDate costDate, BigDecimal amount, String carrier, String note,
                                  String createdByName, Instant createdAt, boolean voided, String voidedByName,
                                  Instant voidedAt, String voidReason) {
    }

    public record TransferEventRow(Long id, String type, String detail, String userName, Instant createdAt) {
    }

    /** One request with its cost lines, its history (newest first) and the job-card bills made from it. */
    public record TransferDetail(TransferRow request, List<TransferCostRow> costs, List<TransferEventRow> events,
                                 List<MovementRow> uses) {
    }

    // --- changing a part's ID ---

    public record PartCodeChange(@NotBlank @Size(max = 40) String newCode, @NotBlank @Size(max = 500) String reason) {
    }

    public record PartCodeChangeResult(Long partId, String oldCode, String newCode) {
    }

    public record PartCodeHistoryRow(String oldCode, String newCode, String reason, String userName, Instant changedAt) {
    }

    // --- permission grid (Owner) ---

    public record PermissionInfo(String key, String label) {
    }

    public record RoleGrid(String role, String label, Map<String, Boolean> values) {
    }

    public record PermissionGrid(List<PermissionInfo> permissions, List<RoleGrid> roles) {
    }

    /** role name -> permission name -> allowed. Only the cells sent are changed. */
    public record PermissionUpdate(@NotNull Map<String, Map<String, Boolean>> grid) {
    }

    // --- Owner dashboard ---

    public record BranchTotal(Long branchId, String code, String name, int partsHeld, long units,
                              BigDecimal value, long billsThisMonth, long unitsBilledThisMonth) {
    }

    public record Dashboard(List<BranchTotal> branches, int partCount, long totalUnits, BigDecimal totalValue,
                            Map<String, Long> requestCounts, List<MovementRow> recent,
                            long floatUnitsOut, long floatsOverdue) {
    }

    // --- bin numbers and reclassifying (rev 106) ---

    /** A blank bin clears it. */
    public record BinChangeRequest(@NotNull Long branchId, @NotNull Long partId, @NotNull PartType partType,
                                   @NotNull PartQuality quality, @Size(max = 60) String bin) {
    }

    public record BinChangeRow(Long id, String branchCode, PartType partType, PartQuality quality, String oldBin,
                               String newBin, String userName, Instant changedAt) {
    }

    /** Move {@code quantity} units from one type / quality to another, with a reason. */
    public record ReclassifyRequest(@NotNull Long branchId, @NotNull Long partId, @NotNull PartType partType,
                                    @NotNull PartQuality quality, @NotNull PartType toType, PartQuality toQuality,
                                    @NotNull @Positive Integer quantity, @NotBlank @Size(max = 400) String reason,
                                    @Size(max = 60) String bin) {
    }

    // --- float parts lent to the showroom (rev 106) ---

    public record FloatIssueRequest(@NotNull Long branchId, @NotNull Long partId, PartQuality quality,
                                    @NotNull @Positive Integer quantity, @NotBlank @Size(max = 120) String issuedTo,
                                    @Size(max = 500) String purpose, java.time.LocalDate expectedReturn) {
    }

    /** A blank bin keeps the line's current bin. */
    public record FloatReturnRequest(@NotNull @Positive Integer quantity, @Size(max = 60) String bin,
                                     @Size(max = 300) String note) {
    }

    public record FloatRow(Long id, String floatNo, Long branchId, String branchCode, Long partId, String partCode,
                           String description, PartQuality quality, int quantity, int qtyReturned, int qtyLost,
                           int qtyOut, String issuedTo, String purpose, java.time.LocalDate expectedReturn,
                           String issuedByName, Instant issuedAt, String lostReason, String closedByName,
                           Instant closedAt, boolean overdue, boolean canReturn, boolean canClose) {
    }
}
