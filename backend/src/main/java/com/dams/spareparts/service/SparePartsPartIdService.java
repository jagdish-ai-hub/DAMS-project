package com.dams.spareparts.service;

import com.dams.common.exception.DamsException;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeChange;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeChangeResult;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeHistoryRow;
import com.dams.spareparts.entity.InvPart;
import com.dams.spareparts.entity.InvPartCodeHistory;
import com.dams.spareparts.entity.SparePermission;
import com.dams.spareparts.repository.InvPartCodeHistoryRepository;
import com.dams.spareparts.repository.InvPartRepository;
import com.dams.spareparts.service.SparePartsAccess.Caller;
import com.dams.spareparts.util.SparePartsText;
import com.dams.user.repository.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Re-numbering a part. A manufacturer can give a part a new ID (EIC2 in 2024, EIC3 in 2026) while older vehicles still come
 * in with the old one. This special operation sets the part's current code to the new one and keeps every earlier ID in
 * {@code inv_part_code_history}, so the part is found by any ID. Stock rows, ledger rows and requests point at the part's
 * id, not its code, so nothing else has to move.
 */
@Service
public class SparePartsPartIdService {

    private static final Logger log = LoggerFactory.getLogger(SparePartsPartIdService.class);

    private final SparePartsAccess access;
    private final InvPartRepository partRepo;
    private final InvPartCodeHistoryRepository historyRepo;
    private final AppUserRepository userRepo;
    private final PartCodes partCodes;

    public SparePartsPartIdService(SparePartsAccess access,
                                   InvPartRepository partRepo,
                                   InvPartCodeHistoryRepository historyRepo,
                                   AppUserRepository userRepo,
                                   PartCodes partCodes) {
        this.access = access;
        this.partRepo = partRepo;
        this.historyRepo = historyRepo;
        this.userRepo = userRepo;
        this.partCodes = partCodes;
    }

    @Transactional
    public PartCodeChangeResult changeCode(Long partId, PartCodeChange request) {
        Caller caller = access.requireViewer();
        access.requirePermission(caller, SparePermission.CHANGE_PART_ID);
        InvPart part = partRepo.findByIdAndOrgId(partId, caller.orgId())
            .orElseThrow(() -> DamsException.notFound("Part", partId));

        String newCode = SparePartsText.normalizePartCode(request.newCode());
        if (newCode.isEmpty()) {
            throw DamsException.badRequest("The new part ID is required");
        }
        if (newCode.length() > 40) {
            throw DamsException.badRequest("Part ID is longer than 40 characters");
        }
        String oldCode = part.getPartCode();
        if (newCode.equals(oldCode)) {
            throw DamsException.badRequest("The part already has the ID " + oldCode);
        }
        InvPart owner = partCodes.resolveOne(caller.orgId(), newCode);
        if (owner != null && !owner.getId().equals(part.getId())) {
            throw DamsException.conflict(newCode + " already belongs to another part (" + owner.getPartCode() + " – "
                + owner.getDescription() + "). An ID can identify only one part.");
        }

        InvPartCodeHistory h = new InvPartCodeHistory();
        h.setOrgId(caller.orgId());
        h.setPartId(part.getId());
        h.setOldCode(oldCode);
        h.setNewCode(newCode);
        h.setReason(request.reason().trim());
        h.setChangedBy(caller.userId());
        historyRepo.save(h);

        part.setPartCode(newCode);
        partRepo.save(part);
        log.info("Part ID changed: orgId={} partId={} {} -> {} userId={}", caller.orgId(), part.getId(), oldCode, newCode, caller.userId());
        return new PartCodeChangeResult(part.getId(), oldCode, newCode);
    }

    /** Every change of this part's ID, newest first. */
    @Transactional(readOnly = true)
    public List<PartCodeHistoryRow> history(Long partId) {
        Caller caller = access.requireViewer();
        partRepo.findByIdAndOrgId(partId, caller.orgId()).orElseThrow(() -> DamsException.notFound("Part", partId));
        List<InvPartCodeHistory> rows = historyRepo.findByOrgIdAndPartIdOrderByIdDesc(caller.orgId(), partId);
        Set<Long> userIds = rows.stream().map(InvPartCodeHistory::getChangedBy).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> names = new HashMap<>();
        userRepo.findAllById(userIds).forEach(u -> names.put(u.getId(), u.getName()));
        return rows.stream().map(h -> new PartCodeHistoryRow(h.getOldCode(), h.getNewCode(), h.getReason(),
            h.getChangedBy() == null ? "System" : names.getOrDefault(h.getChangedBy(), "User #" + h.getChangedBy()),
            h.getChangedAt())).toList();
    }
}
