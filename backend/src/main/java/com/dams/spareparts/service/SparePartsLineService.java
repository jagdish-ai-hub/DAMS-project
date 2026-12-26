package com.dams.spareparts.service;

import com.dams.branch.entity.Branch;
import com.dams.branch.repository.BranchRepository;
import com.dams.common.exception.DamsException;
import com.dams.common.security.ActingDetails;
import com.dams.spareparts.dto.SparePartsDtos.ActionResult;
import com.dams.spareparts.dto.SparePartsDtos.BinChangeRequest;
import com.dams.spareparts.dto.SparePartsDtos.BinChangeRow;
import com.dams.spareparts.dto.SparePartsDtos.ReclassifyRequest;
import com.dams.spareparts.entity.InvBinChange;
import com.dams.spareparts.entity.InvPart;
import com.dams.spareparts.entity.InvStock;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.entity.SparePermission;
import com.dams.spareparts.entity.StockLine;
import com.dams.spareparts.repository.InvBinChangeRepository;
import com.dams.spareparts.repository.InvStockRepository;
import com.dams.spareparts.service.SparePartsAccess.Caller;
import com.dams.user.repository.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Changing what a stock line IS rather than how much there is in total (rev 106): its bin number, or moving units to
 * another type / quality (for example New to Used). Quantities still only change through {@link StockLedgerService}.
 */
@Service
public class SparePartsLineService {

    private static final Logger log = LoggerFactory.getLogger(SparePartsLineService.class);

    private final SparePartsAccess access;
    private final SparePartsStockService stockService;
    private final BranchRepository branchRepo;
    private final AppUserRepository userRepo;
    private final InvStockRepository stockRepo;
    private final InvBinChangeRepository binRepo;
    private final StockLedgerService ledger;

    public SparePartsLineService(SparePartsAccess access, SparePartsStockService stockService, BranchRepository branchRepo,
                                 AppUserRepository userRepo, InvStockRepository stockRepo, InvBinChangeRepository binRepo,
                                 StockLedgerService ledger) {
        this.access = access;
        this.stockService = stockService;
        this.branchRepo = branchRepo;
        this.userRepo = userRepo;
        this.stockRepo = stockRepo;
        this.binRepo = binRepo;
        this.ledger = ledger;
    }

    /** Gives a line a new bin number (or clears it). The old and new numbers are kept. */
    @Transactional
    public ActionResult changeBin(BinChangeRequest request) {
        Caller caller = access.requireViewer();
        access.require(caller, SparePermission.CHANGE_BIN, request.branchId());
        Branch branch = stockService.requireActiveBranch(caller.orgId(), request.branchId());
        InvPart part = stockService.requirePart(caller.orgId(), request.partId());
        StockLine line = StockLine.of(request.partType(), request.quality());

        InvStock stock = stockRepo.findLocked(caller.orgId(), branch.getId(), part.getId(), line.type(), line.quality())
            .orElseThrow(() -> DamsException.badRequest(branch.getCode() + " has no " + line.label() + " stock of " + part.getPartCode()));
        String bin = request.bin() == null || request.bin().isBlank() ? null : request.bin().trim();
        String old = stock.getBin();
        if (Objects.equals(old, bin)) {
            throw DamsException.badRequest("The bin number is already " + (old == null ? "blank" : old));
        }
        stock.setBin(bin);
        stock.setUpdatedAt(Instant.now());
        stockRepo.save(stock);

        InvBinChange change = new InvBinChange();
        change.setOrgId(caller.orgId());
        change.setBranchId(branch.getId());
        change.setPartId(part.getId());
        change.setPartType(line.type());
        change.setQuality(line.quality());
        change.setOldBin(old);
        change.setNewBin(bin);
        change.setChangedBy(caller.userId());
        change.setActingRole(ActingDetails.isActing() ? ActingDetails.actingRole().name() : null);
        binRepo.save(change);
        log.info("Bin changed: orgId={} branchId={} partId={} line={} from={} to={} userId={}",
            caller.orgId(), branch.getId(), part.getId(), line.label(), old, bin, caller.userId());
        return new ActionResult(part.getId(), stock.getQuantity(), null);
    }

    /** Every bin change of a part, newest first. */
    @Transactional(readOnly = true)
    public List<BinChangeRow> binHistory(Long partId) {
        Caller caller = access.requireViewer();
        stockService.requirePart(caller.orgId(), partId);
        List<InvBinChange> rows = binRepo.findByOrgIdAndPartIdOrderByIdDesc(caller.orgId(), partId);
        Map<Long, String> codes = branchRepo.findByOrgIdOrderByCodeAsc(caller.orgId()).stream()
            .collect(Collectors.toMap(Branch::getId, Branch::getCode));
        Map<Long, String> names = new HashMap<>();
        userRepo.findAllById(rows.stream().map(InvBinChange::getChangedBy).filter(Objects::nonNull).collect(Collectors.toSet()))
            .forEach(u -> names.put(u.getId(), u.getName()));
        return rows.stream().map(c -> new BinChangeRow(c.getId(), codes.getOrDefault(c.getBranchId(), "#" + c.getBranchId()),
            c.getPartType(), c.getQuality(), c.getOldBin(), c.getNewBin(),
            c.getChangedBy() == null ? "System" : names.getOrDefault(c.getChangedBy(), "User #" + c.getChangedBy()),
            c.getChangedAt())).toList();
    }

    /** Moves units from one type / quality to another at the same branch: two ledger rows, with the reason on both. */
    @Transactional
    public ActionResult reclassify(ReclassifyRequest request) {
        Caller caller = access.requireViewer();
        access.require(caller, SparePermission.CORRECT_QTY, request.branchId());
        Branch branch = stockService.requireActiveBranch(caller.orgId(), request.branchId());
        InvPart part = stockService.requirePart(caller.orgId(), request.partId());
        StockLine from = StockLine.of(request.partType(), request.quality());
        StockLine to = StockLine.of(request.toType(), request.toQuality());
        if (from.equals(to)) {
            throw DamsException.badRequest("Choose a different type or quality");
        }
        InvStock source = stockRepo.findLocked(caller.orgId(), branch.getId(), part.getId(), from.type(), from.quality())
            .orElse(null);
        int held = source == null ? 0 : source.getQuantity();
        if (held < request.quantity()) {
            throw DamsException.badRequest(branch.getCode() + " holds " + held + " of " + part.getPartCode() + from.suffix()
                + ", so " + request.quantity() + " cannot be changed");
        }
        // A new line with no bin of its own starts in the same bin the units came out of.
        String bin = request.bin();
        if (bin == null || bin.isBlank()) {
            boolean targetHasBin = stockRepo.findByOrgIdAndBranchIdAndPartIdAndPartTypeAndQuality(caller.orgId(), branch.getId(),
                part.getId(), to.type(), to.quality()).map(s -> s.getBin() != null).orElse(false);
            bin = targetHasBin ? null : source.getBin();
        }
        String note = from.label() + " → " + to.label() + ": " + request.reason().trim();

        ledger.post(new StockLedgerService.Posting(caller.orgId(), branch.getId(), part.getId(), from, MovementType.RECLASSIFY,
            -request.quantity(), null, null, null, null, note, null, null, caller.userId()));
        StockLedgerService.Posted in = ledger.post(new StockLedgerService.Posting(caller.orgId(), branch.getId(), part.getId(), to,
            MovementType.RECLASSIFY, request.quantity(), null, bin, null, null, note, null, null, caller.userId()));
        log.info("Stock reclassified: orgId={} branchId={} partId={} from={} to={} quantity={} userId={}",
            caller.orgId(), branch.getId(), part.getId(), from.label(), to.label(), request.quantity(), caller.userId());
        return new ActionResult(part.getId(), in.after(), in.movementId());
    }
}
