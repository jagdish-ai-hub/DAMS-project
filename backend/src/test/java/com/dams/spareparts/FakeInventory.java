package com.dams.spareparts;

import com.dams.spareparts.entity.InvBinChange;
import com.dams.spareparts.entity.InvFloatIssue;
import com.dams.spareparts.entity.InvImport;
import com.dams.spareparts.entity.PartQuality;
import com.dams.spareparts.entity.PartType;
import com.dams.spareparts.entity.StockLine;
import com.dams.spareparts.entity.InvMovement;
import com.dams.spareparts.entity.InvPart;
import com.dams.spareparts.entity.InvPartCodeHistory;
import com.dams.spareparts.entity.InvTransferCost;
import com.dams.spareparts.entity.InvTransferEvent;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.entity.InvStock;
import com.dams.spareparts.entity.InvTransfer;
import com.dams.spareparts.entity.TransferStatus;
import com.dams.spareparts.repository.InvBinChangeRepository;
import com.dams.spareparts.repository.InvFloatIssueRepository;
import com.dams.spareparts.repository.InvImportRepository;
import com.dams.spareparts.repository.InvMovementRepository;
import com.dams.spareparts.repository.InvPartCodeHistoryRepository;
import com.dams.spareparts.repository.InvPartRepository;
import com.dams.spareparts.repository.InvTransferCostRepository;
import com.dams.spareparts.repository.InvTransferEventRepository;
import com.dams.spareparts.service.PartCodes;
import com.dams.spareparts.repository.InvStockRepository;
import com.dams.spareparts.repository.InvTransferRepository;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Spare Parts tables as plain in-memory maps behind the real repository interfaces, so a test can run the REAL
 * services (ledger, stock, transfers, upload) end to end and then check the one rule that matters:
 * a branch's quantity always equals the sum of its ledger rows. Only Spring Data is faked, none of the module's logic.
 */
final class FakeInventory {

    static final long ORG = 1L;

    final Map<String, InvStock> stock = new LinkedHashMap<>();
    final List<InvMovement> ledger = new ArrayList<>();
    final Map<Long, InvTransfer> transfers = new LinkedHashMap<>();
    final Map<Long, InvPart> parts = new LinkedHashMap<>();
    final List<InvImport> imports = new ArrayList<>();
    final List<InvPartCodeHistory> codeHistory = new ArrayList<>();
    final List<InvTransferCost> costs = new ArrayList<>();
    final List<InvTransferEvent> events = new ArrayList<>();
    final List<InvFloatIssue> floats = new ArrayList<>();
    final List<InvBinChange> binChanges = new ArrayList<>();

    final InvStockRepository stockRepo = mock(InvStockRepository.class);
    final InvMovementRepository movementRepo = mock(InvMovementRepository.class);
    final InvTransferRepository transferRepo = mock(InvTransferRepository.class);
    final InvPartRepository partRepo = mock(InvPartRepository.class);
    final InvImportRepository importRepo = mock(InvImportRepository.class);
    final InvPartCodeHistoryRepository historyRepo = mock(InvPartCodeHistoryRepository.class);
    final InvTransferCostRepository costRepo = mock(InvTransferCostRepository.class);
    final InvTransferEventRepository eventRepo = mock(InvTransferEventRepository.class);
    final InvFloatIssueRepository floatRepo = mock(InvFloatIssueRepository.class);
    final InvBinChangeRepository binRepo = mock(InvBinChangeRepository.class);
    final PartCodes partCodes = new PartCodes(partRepo, historyRepo);

    private long nextId = 100;

    @SuppressWarnings("unchecked")
    FakeInventory() {
        // stock: one entry per line (branch, part, type, quality)
        when(stockRepo.insertIfAbsent(anyLong(), anyLong(), anyLong(), anyString(), anyString())).thenAnswer(inv -> {
            PartType type = PartType.valueOf(inv.getArgument(3));
            PartQuality quality = PartQuality.valueOf(inv.getArgument(4));
            String key = key(inv.getArgument(1), inv.getArgument(2), type, quality);
            if (stock.containsKey(key)) {
                return 0;
            }
            InvStock s = new InvStock();
            ReflectionTestUtils.setField(s, "id", nextId++);
            s.setOrgId(inv.getArgument(0));
            ReflectionTestUtils.setField(s, "branchId", inv.getArgument(1));
            ReflectionTestUtils.setField(s, "partId", inv.getArgument(2));
            s.setLine(new StockLine(type, quality));
            stock.put(key, s);
            return 1;
        });
        when(stockRepo.findLocked(anyLong(), anyLong(), anyLong(), any(PartType.class), any(PartQuality.class))).thenAnswer(inv ->
            Optional.ofNullable(stock.get(key(inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4)))));
        when(stockRepo.findByOrgIdAndBranchIdAndPartIdAndPartTypeAndQuality(anyLong(), anyLong(), anyLong(), any(PartType.class),
            any(PartQuality.class))).thenAnswer(inv ->
            Optional.ofNullable(stock.get(key(inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4)))));
        when(stockRepo.findByOrgIdAndPartIdIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(1);
            return stock.values().stream().filter(s -> ids.contains(s.getPartId())).collect(Collectors.toList());
        });
        when(stockRepo.findByOrgId(anyLong())).thenAnswer(inv -> new ArrayList<>(stock.values()));
        when(stockRepo.save(any(InvStock.class))).thenAnswer(inv -> inv.getArgument(0));

        // float parts and bin changes
        when(floatRepo.save(any(InvFloatIssue.class))).thenAnswer(inv -> {
            InvFloatIssue f = inv.getArgument(0);
            if (f.getId() == null) {
                ReflectionTestUtils.setField(f, "id", nextId++);
                floats.add(f);
            }
            return f;
        });
        when(floatRepo.findLocked(anyLong(), anyLong())).thenAnswer(inv ->
            floats.stream().filter(f -> f.getId().equals(inv.<Long>getArgument(0))).findFirst());
        when(floatRepo.findOpen(anyLong())).thenAnswer(inv ->
            floats.stream().filter(f -> f.outstanding() > 0).collect(Collectors.toList()));
        when(floatRepo.findByOrgIdOrderByIdDesc(anyLong(), any(Pageable.class))).thenAnswer(inv ->
            floats.stream().sorted(Comparator.comparing(InvFloatIssue::getId).reversed()).collect(Collectors.toList()));
        when(binRepo.save(any(InvBinChange.class))).thenAnswer(inv -> {
            InvBinChange c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "id", nextId++);
            binChanges.add(c);
            return c;
        });
        when(binRepo.findByOrgIdAndPartIdOrderByIdDesc(anyLong(), anyLong())).thenAnswer(inv ->
            binChanges.stream().filter(c -> c.getPartId().equals(inv.<Long>getArgument(1)))
                .sorted(Comparator.comparing(InvBinChange::getId).reversed()).collect(Collectors.toList()));

        // ledger
        when(movementRepo.save(any(InvMovement.class))).thenAnswer(inv -> {
            InvMovement m = inv.getArgument(0);
            ReflectionTestUtils.setField(m, "id", nextId++);
            ledger.add(m);
            return m;
        });
        when(movementRepo.findAll(any(Specification.class), any(Pageable.class))).thenAnswer(inv -> {
            List<InvMovement> newestFirst = new ArrayList<>(ledger);
            java.util.Collections.reverse(newestFirst);
            return new PageImpl<>(newestFirst);
        });

        // transfers
        when(transferRepo.save(any(InvTransfer.class))).thenAnswer(inv -> {
            InvTransfer t = inv.getArgument(0);
            if (t.getId() == null) {
                ReflectionTestUtils.setField(t, "id", nextId++);
            }
            transfers.put(t.getId(), t);
            return t;
        });
        when(transferRepo.findLocked(anyLong(), anyLong())).thenAnswer(inv -> Optional.ofNullable(transfers.get(inv.<Long>getArgument(0))));
        when(transferRepo.findByOrgIdOrderByIdDesc(anyLong(), any(Pageable.class))).thenAnswer(inv ->
            transfers.values().stream().sorted(Comparator.comparing(InvTransfer::getId).reversed()).collect(Collectors.toList()));
        when(transferRepo.inTransitByPart(anyLong())).thenAnswer(inv -> {
            Map<Long, Integer> sums = new LinkedHashMap<>();
            transfers.values().stream().filter(t -> t.getStatus() == TransferStatus.SENT)
                .forEach(t -> sums.merge(t.getPartId(), t.getQtySent(), Integer::sum));
            List<Object[]> rows = new ArrayList<>();
            sums.forEach((part, qty) -> rows.add(new Object[]{part, (long) qty}));
            return rows;
        });

        // parts
        when(partRepo.save(any(InvPart.class))).thenAnswer(inv -> {
            InvPart p = inv.getArgument(0);
            if (p.getId() == null) {
                ReflectionTestUtils.setField(p, "id", nextId++);
            }
            parts.put(p.getId(), p);
            return p;
        });
        when(partRepo.findByIdAndOrgId(anyLong(), anyLong())).thenAnswer(inv -> Optional.ofNullable(parts.get(inv.<Long>getArgument(0))));
        when(partRepo.findByOrgIdAndPartCode(anyLong(), anyString())).thenAnswer(inv ->
            parts.values().stream().filter(p -> p.getPartCode().equals(inv.getArgument(1))).findFirst());
        when(partRepo.findByOrgIdAndPartCodeIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<String> codes = inv.getArgument(1);
            return parts.values().stream().filter(p -> codes.contains(p.getPartCode())).collect(Collectors.toList());
        });
        when(partRepo.findByOrgIdAndIdIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(1);
            return parts.values().stream().filter(p -> ids.contains(p.getId())).collect(Collectors.toList());
        });
        when(partRepo.search(anyLong(), anyString(), any(Pageable.class))).thenAnswer(inv -> {
            String q = inv.<String>getArgument(1).toLowerCase();
            return parts.values().stream()
                .filter(p -> q.isEmpty() || p.getPartCode().toLowerCase().contains(q) || p.getDescription().toLowerCase().contains(q)
                    || codeHistory.stream().anyMatch(h -> h.getPartId().equals(p.getId()) && h.getOldCode().toLowerCase().contains(q)))
                .sorted(Comparator.comparing(InvPart::getPartCode)).collect(Collectors.toList());
        });

        // movement queries used by requests
        when(movementRepo.usedByTransfer(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(1);
            Map<Long, Long> sums = new LinkedHashMap<>();
            ledger.stream().filter(m -> m.getMovementType() == MovementType.BILLED && m.getTransferId() != null && ids.contains(m.getTransferId()))
                .forEach(m -> sums.merge(m.getTransferId(), (long) -m.getQtyChange(), Long::sum));
            List<Object[]> rows = new ArrayList<>();
            sums.forEach((t, q) -> rows.add(new Object[]{t, q}));
            return rows;
        });
        when(movementRepo.findByOrgIdAndTransferIdAndMovementTypeOrderByIdAsc(anyLong(), anyLong(), any(MovementType.class))).thenAnswer(inv ->
            ledger.stream().filter(m -> inv.<Long>getArgument(1).equals(m.getTransferId()) && m.getMovementType() == inv.<MovementType>getArgument(2))
                .collect(Collectors.toList()));
        when(transferRepo.findByIdAndOrgId(anyLong(), anyLong())).thenAnswer(inv -> Optional.ofNullable(transfers.get(inv.<Long>getArgument(0))));

        // part ID history, transport cost, request history
        when(historyRepo.save(any(InvPartCodeHistory.class))).thenAnswer(inv -> {
            InvPartCodeHistory h = inv.getArgument(0);
            ReflectionTestUtils.setField(h, "id", nextId++);
            codeHistory.add(h);
            return h;
        });
        when(historyRepo.findByOrgIdAndOldCodeIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<String> codes = inv.getArgument(1);
            return codeHistory.stream().filter(h -> codes.contains(h.getOldCode())).collect(Collectors.toList());
        });
        when(historyRepo.findByOrgIdAndPartIdIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(1);
            return codeHistory.stream().filter(h -> ids.contains(h.getPartId())).collect(Collectors.toList());
        });
        when(historyRepo.findByOrgIdAndPartIdOrderByIdDesc(anyLong(), anyLong())).thenAnswer(inv ->
            codeHistory.stream().filter(h -> h.getPartId().equals(inv.<Long>getArgument(1)))
                .sorted(Comparator.comparing(InvPartCodeHistory::getId).reversed()).collect(Collectors.toList()));
        when(costRepo.save(any(InvTransferCost.class))).thenAnswer(inv -> {
            InvTransferCost c = inv.getArgument(0);
            if (c.getId() == null) {
                ReflectionTestUtils.setField(c, "id", nextId++);
                costs.add(c);
            }
            return c;
        });
        when(costRepo.findByOrgIdAndTransferIdIn(anyLong(), anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(1);
            return costs.stream().filter(c -> ids.contains(c.getTransferId())).collect(Collectors.toList());
        });
        when(costRepo.findByOrgIdAndTransferIdOrderByIdAsc(anyLong(), anyLong())).thenAnswer(inv ->
            costs.stream().filter(c -> c.getTransferId().equals(inv.<Long>getArgument(1))).collect(Collectors.toList()));
        when(costRepo.findByIdAndOrgIdAndTransferId(anyLong(), anyLong(), anyLong())).thenAnswer(inv ->
            costs.stream().filter(c -> c.getId().equals(inv.<Long>getArgument(0)) && c.getTransferId().equals(inv.<Long>getArgument(2))).findFirst());
        when(eventRepo.save(any(InvTransferEvent.class))).thenAnswer(inv -> {
            InvTransferEvent e = inv.getArgument(0);
            ReflectionTestUtils.setField(e, "id", nextId++);
            events.add(e);
            return e;
        });
        when(eventRepo.findByOrgIdAndTransferIdOrderByIdDesc(anyLong(), anyLong())).thenAnswer(inv ->
            events.stream().filter(e -> e.getTransferId().equals(inv.<Long>getArgument(1)))
                .sorted(Comparator.comparing(InvTransferEvent::getId).reversed()).collect(Collectors.toList()));

        // imports
        when(importRepo.save(any(InvImport.class))).thenAnswer(inv -> {
            InvImport i = inv.getArgument(0);
            if (i.getId() == null) {
                ReflectionTestUtils.setField(i, "id", nextId++);
            }
            imports.add(i);
            return i;
        });
    }

    static String key(Object branchId, Object partId, Object type, Object quality) {
        return branchId + "|" + partId + "|" + type + "|" + quality;
    }

    /** The branch's quantity of a part, over every type and quality. */
    int quantity(long branchId, long partId) {
        return stock.values().stream().filter(s -> s.getBranchId() == branchId && s.getPartId() == partId)
            .mapToInt(InvStock::getQuantity).sum();
    }

    /** One line's quantity. */
    int quantity(long branchId, long partId, PartType type, PartQuality quality) {
        InvStock s = stock.get(key(branchId, partId, type, quality));
        return s == null ? 0 : s.getQuantity();
    }

    /** The module's core promise: for every stock line, quantity == sum of its ledger rows (and never below zero). */
    void assertLedgerAddsUp() {
        for (InvStock s : stock.values()) {
            long sum = ledger.stream().filter(m -> m.getBranchId().equals(s.getBranchId()) && m.getPartId().equals(s.getPartId())
                && m.getPartType() == s.getPartType() && m.getQuality() == s.getQuality()).mapToLong(InvMovement::getQtyChange).sum();
            if (sum != s.getQuantity() || s.getQuantity() < 0) {
                throw new AssertionError("Branch " + s.getBranchId() + " part " + s.getPartId() + " " + s.line().label() + ": quantity "
                    + s.getQuantity() + " but the ledger sums to " + sum);
            }
        }
    }

    InvPart part(String code, String description) {
        InvPart p = new InvPart();
        p.setOrgId(ORG);
        p.setPartCode(code);
        p.setDescription(description);
        return partRepo.save(p);
    }
}
