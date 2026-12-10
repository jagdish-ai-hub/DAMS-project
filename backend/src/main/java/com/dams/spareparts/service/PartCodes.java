package com.dams.spareparts.service;

import com.dams.spareparts.entity.InvPart;
import com.dams.spareparts.entity.InvPartCodeHistory;
import com.dams.spareparts.repository.InvPartCodeHistoryRepository;
import com.dams.spareparts.repository.InvPartRepository;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Finds a part by ANY of its IDs. A manufacturer can re-number a part (EIC2 in 2024, EIC3 in 2026) while older vehicles
 * still carry the old one, so a typed or uploaded code resolves to the part whether it is the current code or an earlier one.
 */
@Component
public class PartCodes {

    private final InvPartRepository partRepo;
    private final InvPartCodeHistoryRepository historyRepo;

    public PartCodes(InvPartRepository partRepo, InvPartCodeHistoryRepository historyRepo) {
        this.partRepo = partRepo;
        this.historyRepo = historyRepo;
    }

    /**
     * Each typed (already normalised) code mapped to its part, matching the current code first and an earlier ID
     * otherwise. Codes that match nothing are absent from the result.
     */
    public Map<String, InvPart> resolve(Long orgId, Collection<String> codes) {
        Map<String, InvPart> out = new HashMap<>();
        if (codes.isEmpty()) {
            return out;
        }
        partRepo.findByOrgIdAndPartCodeIn(orgId, codes).forEach(p -> out.put(p.getPartCode(), p));
        Set<String> rest = codes.stream().filter(c -> !out.containsKey(c)).collect(Collectors.toSet());
        if (!rest.isEmpty()) {
            List<InvPartCodeHistory> rows = historyRepo.findByOrgIdAndOldCodeIn(orgId, rest);
            Map<Long, InvPart> parts = partRepo.findByOrgIdAndIdIn(orgId, rows.stream().map(InvPartCodeHistory::getPartId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(InvPart::getId, p -> p));
            // Newest change last, so if a code was somehow recorded twice the latest part wins.
            rows.stream().sorted(java.util.Comparator.comparing(InvPartCodeHistory::getId)).forEach(h -> {
                InvPart part = parts.get(h.getPartId());
                if (part != null) {
                    out.put(h.getOldCode(), part);
                }
            });
        }
        return out;
    }

    public InvPart resolveOne(Long orgId, String code) {
        return resolve(orgId, List.of(code)).get(code);
    }

    /** Earlier IDs of each part, oldest first (parts with none are absent). */
    public Map<Long, List<String>> earlierCodes(Long orgId, Collection<Long> partIds) {
        Map<Long, List<String>> out = new HashMap<>();
        if (partIds.isEmpty()) {
            return out;
        }
        historyRepo.findByOrgIdAndPartIdIn(orgId, partIds).stream()
            .sorted(java.util.Comparator.comparing(InvPartCodeHistory::getId))
            .forEach(h -> out.computeIfAbsent(h.getPartId(), k -> new java.util.ArrayList<>()).add(h.getOldCode()));
        return out;
    }
}
