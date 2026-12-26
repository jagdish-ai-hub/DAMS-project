package com.dams.spareparts.controller;

import com.dams.common.time.OrgTime;
import com.dams.spareparts.dto.SparePartsDtos.AccessInfo;
import com.dams.spareparts.dto.SparePartsDtos.ActionResult;
import com.dams.spareparts.dto.SparePartsDtos.AddPartRequest;
import com.dams.spareparts.dto.SparePartsDtos.BillRequest;
import com.dams.spareparts.dto.SparePartsDtos.CorrectRequest;
import com.dams.spareparts.dto.SparePartsDtos.Dashboard;
import com.dams.spareparts.dto.SparePartsDtos.ImportConfirm;
import com.dams.spareparts.dto.SparePartsDtos.ImportPreview;
import com.dams.spareparts.dto.SparePartsDtos.ImportResult;
import com.dams.spareparts.dto.SparePartsDtos.MovementRow;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeChange;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeChangeResult;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeHistoryRow;
import com.dams.spareparts.dto.SparePartsDtos.PermissionGrid;
import com.dams.spareparts.dto.SparePartsDtos.PermissionUpdate;
import com.dams.spareparts.dto.SparePartsDtos.StockPage;
import com.dams.spareparts.dto.SparePartsDtos.TransferCostCreate;
import com.dams.spareparts.dto.SparePartsDtos.TransferCreate;
import com.dams.spareparts.dto.SparePartsDtos.TransferDetail;
import com.dams.spareparts.dto.SparePartsDtos.TransferEdit;
import com.dams.spareparts.dto.SparePartsDtos.TransferReason;
import com.dams.spareparts.dto.SparePartsDtos.TransferRow;
import com.dams.spareparts.dto.SparePartsDtos.TransferSend;
import com.dams.spareparts.dto.SparePartsDtos.TransferUse;
import com.dams.spareparts.entity.ImportMode;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.service.SparePartsFloatService;
import com.dams.spareparts.service.SparePartsLineService;
import com.dams.spareparts.entity.PartType;
import com.dams.spareparts.dto.SparePartsDtos.FloatRow;
import com.dams.spareparts.dto.SparePartsDtos.FloatReturnRequest;
import com.dams.spareparts.dto.SparePartsDtos.FloatIssueRequest;
import com.dams.spareparts.dto.SparePartsDtos.ReclassifyRequest;
import com.dams.spareparts.dto.SparePartsDtos.BinChangeRow;
import com.dams.spareparts.dto.SparePartsDtos.BinChangeRequest;
import com.dams.spareparts.entity.TransferStatus;
import com.dams.spareparts.service.SparePartsAccess;
import com.dams.spareparts.service.SparePartsDashboardService;
import com.dams.spareparts.service.SparePartsImportService;
import com.dams.spareparts.service.SparePartsPartIdService;
import com.dams.spareparts.service.SparePartsPermissionService;
import com.dams.spareparts.service.SparePartsStockService;
import com.dams.spareparts.service.SparePartsTransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * Spare Parts module API (docs/modules/spare-parts.md). Every call except GET /access returns 403 while the module is
 * switched off for the organization; the rules themselves (who may do what, at which branch) live in the services.
 */
@RestController
@RequestMapping("/api/v1/spare-parts")
@Tag(name = "Spare Parts", description = "Local spare stock per branch, billing against job cards, branch requests")
@SecurityRequirement(name = "bearerAuth")
public class SparePartsController {

    /** The three roles that may look at stock. The services re-check everything against the database. */
    private static final String VIEWERS = "hasAnyAuthority('OWNER','INVENTORY_MANAGER','STORE_KEEPER')";

    private final SparePartsAccess access;
    private final SparePartsStockService stockService;
    private final SparePartsImportService importService;
    private final SparePartsTransferService transferService;
    private final SparePartsPermissionService permissionService;
    private final SparePartsDashboardService dashboardService;
    private final SparePartsPartIdService partIdService;
    private final SparePartsLineService lineService;
    private final SparePartsFloatService floatService;

    public SparePartsController(SparePartsAccess access,
                                SparePartsStockService stockService,
                                SparePartsImportService importService,
                                SparePartsTransferService transferService,
                                SparePartsPermissionService permissionService,
                                SparePartsDashboardService dashboardService,
                                SparePartsPartIdService partIdService,
                                SparePartsLineService lineService,
                                SparePartsFloatService floatService) {
        this.lineService = lineService;
        this.floatService = floatService;
        this.partIdService = partIdService;
        this.access = access;
        this.stockService = stockService;
        this.importService = importService;
        this.transferService = transferService;
        this.permissionService = permissionService;
        this.dashboardService = dashboardService;
    }

    // --- access ---

    @GetMapping("/access")
    @Operation(summary = "Is the module on for me, and what may I do? (any signed-in user; never 403)")
    public AccessInfo access() {
        return access.describe();
    }

    // --- stock ---

    @GetMapping("/stock")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Parts with the quantity in every branch (search by part ID or description)")
    public StockPage stock(@RequestParam(required = false) String q,
                           @RequestParam(required = false) Long branchId,
                           @RequestParam(defaultValue = "false") boolean inStockOnly,
                           @RequestParam(required = false) PartType type) {
        return stockService.search(q, branchId, inStockOnly, type);
    }

    @GetMapping("/movements")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "The stock ledger, newest first")
    public List<MovementRow> movements(@RequestParam(required = false) Long branchId,
                                       @RequestParam(required = false) Long partId,
                                       @RequestParam(required = false) MovementType type,
                                       @RequestParam(required = false) String reference,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(required = false) Integer limit) {
        return stockService.movements(branchId, partId, type, reference, q, limit);
    }

    @GetMapping("/export/stock")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Stock of every branch as an Excel-friendly CSV, in the owner's sheet layout")
    public ResponseEntity<byte[]> exportStock() {
        byte[] csv = stockService.exportCsv();
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"spare-parts-stock-" + OrgTime.today() + ".csv\"")
            .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
            .body(csv);
    }

    // --- Excel upload (two steps: preview, then confirm) ---

    @PostMapping(value = "/imports/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Read an Excel file and show what each row would do. Posts nothing.")
    public ImportPreview previewImport(@RequestParam("file") MultipartFile file,
                                       @RequestParam("mode") ImportMode mode) {
        return importService.preview(file, mode);
    }

    @PostMapping("/imports")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Post the valid rows of a previewed upload; invalid rows are returned, not posted")
    public ImportResult confirmImport(@Valid @RequestBody ImportConfirm request) {
        return importService.confirm(request);
    }

    // --- single-part actions ---

    @PostMapping("/parts")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Add a part by hand with an opening quantity at a branch")
    public ActionResult addPart(@Valid @RequestBody AddPartRequest request) {
        return stockService.addPart(request);
    }

    @PostMapping("/stock/correct")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Set a branch quantity to the counted number (reason required)")
    public ActionResult correct(@Valid @RequestBody CorrectRequest request) {
        return stockService.correct(request);
    }

    @PostMapping("/bills")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Bill a part to a (non-claim) job card; reduces the branch stock")
    public ActionResult bill(@Valid @RequestBody BillRequest request) {
        return stockService.bill(request);
    }

    @PostMapping("/stock/bin")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Change (or clear) the bin number of one stock line")
    public ActionResult changeBin(@Valid @RequestBody BinChangeRequest request) {
        return lineService.changeBin(request);
    }

    @PostMapping("/stock/reclassify")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Move units from one type / quality to another (reason required)")
    public ActionResult reclassify(@Valid @RequestBody ReclassifyRequest request) {
        return lineService.reclassify(request);
    }

    @GetMapping("/parts/{id}/bin-history")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Every bin number change of a part, newest first")
    public List<BinChangeRow> binHistory(@PathVariable Long id) {
        return lineService.binHistory(id);
    }

    // --- float parts lent to the showroom ---

    @GetMapping("/float-issues")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Float parts issued to the showroom, newest first; open=true keeps those still out")
    public List<FloatRow> floats(@RequestParam(defaultValue = "false") boolean open) {
        return floatService.list(open);
    }

    @PostMapping("/float-issues")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Issue float parts (takes them out of the branch's float stock)")
    public ResponseEntity<FloatRow> issueFloat(@Valid @RequestBody FloatIssueRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(floatService.issue(request));
    }

    @PostMapping("/float-issues/{id}/return")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Take float parts back (some or all)")
    public FloatRow returnFloat(@PathVariable Long id, @Valid @RequestBody FloatReturnRequest request) {
        return floatService.giveBack(id, request);
    }

    @PostMapping("/float-issues/{id}/close-not-returned")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Close a float that did not come back, lost or damaged (reason required)")
    public FloatRow closeFloat(@PathVariable Long id, @Valid @RequestBody TransferReason body) {
        return floatService.closeNotReturned(id, body.reason());
    }

    // --- branch requests ---

    @GetMapping("/transfers")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Branch requests, newest first, with what the caller may do next")
    public List<TransferRow> transfers(@RequestParam(required = false) TransferStatus status,
                                       @RequestParam(required = false) Long branchId) {
        return transferService.list(status, branchId);
    }

    @PostMapping("/transfers")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Ask another branch for a part (changes no stock)")
    public ResponseEntity<TransferRow> createTransfer(@Valid @RequestBody TransferCreate request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(transferService.create(request));
    }

    @PostMapping("/transfers/{id}/send")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Supplying branch marks the part Sent: its stock goes down, the part is in transit")
    public TransferRow send(@PathVariable Long id, @Valid @RequestBody(required = false) TransferSend body) {
        return transferService.send(id, body == null ? null : body.quantity());
    }

    @PostMapping("/transfers/{id}/receive")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Requesting branch marks the part Received: its stock goes up")
    public TransferRow receive(@PathVariable Long id) {
        return transferService.receive(id);
    }

    @PostMapping("/transfers/{id}/decline")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Supplying branch declines a request (reason required)")
    public TransferRow decline(@PathVariable Long id, @Valid @RequestBody TransferReason body) {
        return transferService.decline(id, body.reason());
    }

    @PostMapping("/transfers/{id}/cancel")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Requesting branch withdraws a request that has not been sent (reason required)")
    public TransferRow cancel(@PathVariable Long id, @Valid @RequestBody TransferReason body) {
        return transferService.cancel(id, body.reason());
    }

    @GetMapping("/transfers/{id}")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "One request with its transport cost lines, history and the job-card bills made from it")
    public TransferDetail transfer(@PathVariable Long id) {
        return transferService.detail(id);
    }

    @PatchMapping("/transfers/{id}")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Edit a request: everything but the part while REQUESTED (requesting branch); the note until received")
    public TransferRow editTransfer(@PathVariable Long id, @Valid @RequestBody TransferEdit body) {
        return transferService.edit(id, body);
    }

    @PostMapping("/transfers/{id}/costs")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Add a transport cost line to a request (cost only, no expense or cash effect)")
    public TransferRow addCost(@PathVariable Long id, @Valid @RequestBody TransferCostCreate body) {
        return transferService.addCost(id, body);
    }

    @PostMapping("/transfers/{id}/costs/{costId}/void")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Void a wrong transport cost line (reason required; lines are never deleted)")
    public TransferRow voidCost(@PathVariable Long id, @PathVariable Long costId, @Valid @RequestBody TransferReason body) {
        return transferService.voidCost(id, costId, body.reason());
    }

    @PostMapping("/transfers/{id}/use")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Use received units on a job card from the same request (a bill linked to the request)")
    public TransferRow useTransfer(@PathVariable Long id, @Valid @RequestBody TransferUse body) {
        return transferService.use(id, body);
    }

    // --- part IDs ---

    @PostMapping("/parts/{id}/change-code")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Special operation: give a part a new ID; earlier IDs stay searchable (reason required)")
    public PartCodeChangeResult changePartCode(@PathVariable Long id, @Valid @RequestBody PartCodeChange body) {
        return partIdService.changeCode(id, body);
    }

    @GetMapping("/parts/{id}/history")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Every earlier ID of a part, newest change first")
    public List<PartCodeHistoryRow> partHistory(@PathVariable Long id) {
        return partIdService.history(id);
    }

    // --- Owner ---

    @GetMapping("/dashboard")
    @PreAuthorize(VIEWERS)
    @Operation(summary = "Organization-wide picture: value per branch, billed this month, requests, recent activity")
    public Dashboard dashboard() {
        return dashboardService.dashboard();
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('OWNER')")
    @Operation(summary = "What Inventory Manager and Store Keeper may do (Owner)")
    public PermissionGrid permissions() {
        access.requireOwner();
        return permissionService.grid();
    }

    @PutMapping("/permissions")
    @PreAuthorize("hasAuthority('OWNER')")
    @Operation(summary = "Change what Inventory Manager and Store Keeper may do (Owner)")
    public PermissionGrid updatePermissions(@Valid @RequestBody PermissionUpdate body) {
        SparePartsAccess.Caller owner = access.requireOwner();
        return permissionService.update(body.grid(), owner.userId());
    }
}
