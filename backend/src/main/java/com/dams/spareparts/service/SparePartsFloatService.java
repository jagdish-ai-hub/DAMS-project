package com.dams.spareparts.service;

import com.dams.branch.entity.Branch;
import com.dams.branch.repository.BranchRepository;
import com.dams.common.exception.DamsException;
import com.dams.common.time.OrgTime;
import com.dams.spareparts.dto.SparePartsDtos.FloatIssueRequest;
import com.dams.spareparts.dto.SparePartsDtos.FloatReturnRequest;
import com.dams.spareparts.dto.SparePartsDtos.FloatRow;
import com.dams.spareparts.entity.InvFloatIssue;
import com.dams.spareparts.entity.InvPart;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.entity.PartType;
import com.dams.spareparts.entity.SparePermission;
import com.dams.spareparts.entity.StockLine;
import com.dams.spareparts.repository.InvFloatIssueRepository;
import com.dams.spareparts.repository.InvPartRepository;
import com.dams.spareparts.service.SparePartsAccess.Caller;
import com.dams.user.repository.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Float parts (rev 106): lent to the showroom and expected back. Issuing takes the units out of the branch's Float line,
 * returning puts them back; both go through the ledger with "FL-n" as the reference. A unit that is lost or damaged is
 * written off by closing the record with a reason: it already left the stock when it was issued.
 */
@Service
public class SparePartsFloatService {

    private static final Logger log = LoggerFactory.getLogger(SparePartsFloatService.class);
    private static final int LIST_LIMIT = 300;

    private final SparePartsAccess access;
    private final SparePartsStockService stockService;
    private final BranchRepository branchRepo;
    private final AppUserRepository userRepo;
    private final InvPartRepository partRepo;
    private final InvFloatIssueRepository floatRepo;
    private final StockLedgerService ledger;

    public SparePartsFloatService(SparePartsAccess access, SparePartsStockService stockService, BranchRepository branchRepo,
                                  AppUserRepository userRepo, InvPartRepository partRepo, InvFloatIssueRepository floatRepo,
                                  StockLedgerService ledger) {
        this.access = access;
        this.stockService = stockService;
        this.branchRepo = branchRepo;
        this.userRepo = userRepo;
        this.partRepo = partRepo;
        this.floatRepo = floatRepo;
        this.ledger = ledger;
    }

    /** Floats of every branch (looking is org-wide), newest first; {@code openOnly} keeps those still out. */
    @Transactional(readOnly = true)
    public List<FloatRow> list(boolean openOnly) {
        Caller caller = access.requireViewer();
        List<InvFloatIssue> rows = openOnly ? floatRepo.findOpen(caller.orgId())
            : floatRepo.findByOrgIdOrderByIdDesc(caller.orgId(), PageRequest.of(0, LIST_LIMIT));
        return toRows(caller, rows);
    }

    @Transactional
    public FloatRow issue(FloatIssueRequest request) {
        Caller caller = access.requireViewer();
        access.require(caller, SparePermission.FLOAT_ISSUE, request.branchId());
        Branch branch = stockService.requireActiveBranch(caller.orgId(), request.branchId());
        InvPart part = stockService.requirePart(caller.orgId(), request.partId());
        StockLine line = StockLine.of(PartType.FLOAT, request.quality());
        LocalDate today = OrgTime.today();
        if (request.expectedReturn() != null && request.expectedReturn().isBefore(today)) {
            throw DamsException.badRequest("The expected return date " + request.expectedReturn() + " is in the past");
        }
        int held = stockService.held(caller.orgId(), branch.getId(), part.getId(), line);
        if (held < request.quantity()) {
            throw DamsException.badRequest(branch.getCode() + " holds " + held + " of " + part.getPartCode()
                + " (" + part.getDescription() + ")" + line.suffix() + ", so " + request.quantity() + " cannot be issued");
        }

        InvFloatIssue f = new InvFloatIssue();
        f.setOrgId(caller.orgId());
        f.setBranchId(branch.getId());
        f.setPartId(part.getId());
        f.setQuality(line.quality());
        f.setQuantity(request.quantity());
        f.setIssuedTo(request.issuedTo().trim());
        f.setPurpose(blankToNull(request.purpose()));
        f.setExpectedReturn(request.expectedReturn());
        f.setIssuedBy(caller.userId());
        f = floatRepo.save(f);

        ledger.post(new StockLedgerService.Posting(caller.orgId(), branch.getId(), part.getId(), line, MovementType.FLOAT_ISSUE,
            -request.quantity(), null, null, f.floatNo(), null,
            "Issued to " + f.getIssuedTo() + (f.getPurpose() == null ? "" : ": " + f.getPurpose()), null, null, caller.userId()));
        log.info("Float issued: orgId={} floatId={} branchId={} partId={} quantity={} userId={}",
            caller.orgId(), f.getId(), branch.getId(), part.getId(), request.quantity(), caller.userId());
        return toRows(caller, List.of(f)).get(0);
    }

    /** Some or all of the units came back: they join the same Float line again. */
    @Transactional
    public FloatRow giveBack(Long id, FloatReturnRequest request) {
        Caller caller = access.requireViewer();
        InvFloatIssue f = lockOrFail(caller, id);
        access.require(caller, SparePermission.FLOAT_ISSUE, f.getBranchId());
        requireOpen(f);
        if (request.quantity() > f.outstanding()) {
            throw DamsException.badRequest("Only " + f.outstanding() + " of " + f.floatNo() + " are still out, so "
                + request.quantity() + " cannot be returned");
        }

        String note = "Returned by " + f.getIssuedTo() + (blankToNull(request.note()) == null ? "" : ": " + request.note().trim());
        ledger.post(new StockLedgerService.Posting(caller.orgId(), f.getBranchId(), f.getPartId(),
            new StockLine(PartType.FLOAT, f.getQuality()), MovementType.FLOAT_RETURN, request.quantity(), null,
            request.bin(), f.floatNo(), null, note, null, null, caller.userId()));
        f.setQtyReturned(f.getQtyReturned() + request.quantity());
        if (f.outstanding() == 0) {
            f.setClosedBy(caller.userId());
            f.setClosedAt(Instant.now());
        }
        floatRepo.save(f);
        log.info("Float returned: orgId={} floatId={} quantity={} stillOut={} userId={}",
            caller.orgId(), f.getId(), request.quantity(), f.outstanding(), caller.userId());
        return toRows(caller, List.of(f)).get(0);
    }

    /** What is still out will not come back (lost or damaged): closed with a reason. No stock changes. */
    @Transactional
    public FloatRow closeNotReturned(Long id, String reason) {
        Caller caller = access.requireViewer();
        InvFloatIssue f = lockOrFail(caller, id);
        access.require(caller, SparePermission.CORRECT_QTY, f.getBranchId());
        requireOpen(f);
        if (reason == null || reason.isBlank()) {
            throw DamsException.badRequest("A reason is required to close a float that did not come back");
        }
        int lost = f.outstanding();
        f.setQtyLost(f.getQtyLost() + lost);
        f.setLostReason(reason.trim());
        f.setClosedBy(caller.userId());
        f.setClosedAt(Instant.now());
        floatRepo.save(f);
        log.info("Float closed as not returned: orgId={} floatId={} quantityLost={} userId={}", caller.orgId(), f.getId(), lost, caller.userId());
        return toRows(caller, List.of(f)).get(0);
    }

    // --- helpers ---

    private List<FloatRow> toRows(Caller caller, List<InvFloatIssue> floats) {
        Long orgId = caller.orgId();
        Map<Long, InvPart> parts = partRepo.findByOrgIdAndIdIn(orgId, floats.stream().map(InvFloatIssue::getPartId).collect(Collectors.toSet()))
            .stream().collect(Collectors.toMap(InvPart::getId, p -> p));
        Map<Long, String> codes = branchRepo.findByOrgIdOrderByCodeAsc(orgId).stream()
            .collect(Collectors.toMap(Branch::getId, Branch::getCode));
        Set<Long> userIds = floats.stream().flatMap(f -> Stream.of(f.getIssuedBy(), f.getClosedBy()))
            .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = new HashMap<>();
        userRepo.findAllById(userIds).forEach(u -> names.put(u.getId(), u.getName()));
        LocalDate today = OrgTime.today();

        return floats.stream().map(f -> {
            InvPart part = parts.get(f.getPartId());
            boolean open = f.outstanding() > 0;
            return new FloatRow(f.getId(), f.floatNo(), f.getBranchId(), codes.getOrDefault(f.getBranchId(), "#" + f.getBranchId()),
                f.getPartId(), part == null ? "#" + f.getPartId() : part.getPartCode(), part == null ? "" : part.getDescription(),
                f.getQuality(), f.getQuantity(), f.getQtyReturned(), f.getQtyLost(), f.outstanding(), f.getIssuedTo(),
                f.getPurpose(), f.getExpectedReturn(), f.getIssuedBy() == null ? null : names.get(f.getIssuedBy()), f.getIssuedAt(),
                f.getLostReason(), f.getClosedBy() == null ? null : names.get(f.getClosedBy()), f.getClosedAt(),
                open && f.getExpectedReturn() != null && f.getExpectedReturn().isBefore(today),
                open && access.may(caller, SparePermission.FLOAT_ISSUE, f.getBranchId()),
                open && access.may(caller, SparePermission.CORRECT_QTY, f.getBranchId()));
        }).toList();
    }

    private InvFloatIssue lockOrFail(Caller caller, Long id) {
        return floatRepo.findLocked(id, caller.orgId()).orElseThrow(() -> DamsException.notFound("Float", id));
    }

    private static void requireOpen(InvFloatIssue f) {
        if (f.outstanding() == 0) {
            throw DamsException.conflict(f.floatNo() + " is already closed: nothing is out on it");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
