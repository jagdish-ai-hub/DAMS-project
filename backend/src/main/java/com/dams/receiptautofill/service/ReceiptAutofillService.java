package com.dams.receiptautofill.service;

import com.dams.branch.entity.Branch;
import com.dams.branch.repository.BranchRepository;
import com.dams.common.exception.DamsException;
import com.dams.common.security.BranchScope;
import com.dams.config.TenantContext;
import com.dams.customer.dto.CustomerResponse;
import com.dams.customer.entity.Customer;
import com.dams.customer.repository.CustomerRepository;
import com.dams.customer.service.CustomerService;
import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.invoiceextract.service.InvoiceExtractService;
import com.dams.jobcard.dto.JobCardSearchHit;
import com.dams.jobcard.entity.JobCard;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.jobcard.service.JobCardService;
import com.dams.organization.entity.Organization;
import com.dams.organization.repository.OrganizationRepository;
import com.dams.receive.entity.ReceiveDocument;
import com.dams.receive.entity.WorkflowStatus;
import com.dams.jobcard.repository.ClaimCloseRepository;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receiptautofill.dto.AutofillDtos.Candidate;
import com.dams.receiptautofill.dto.AutofillDtos.Fields;
import com.dams.receiptautofill.dto.AutofillDtos.MatchRequest;
import com.dams.receiptautofill.dto.AutofillDtos.MatchResult;
import com.dams.receiptautofill.dto.AutofillDtos.Outcome;
import com.dams.receiptautofill.dto.AutofillDtos.ReadResult;
import com.dams.receiptautofill.dto.AutofillDtos.Stats;
import com.dams.receiptautofill.dto.AutofillDtos.VehicleMatch;
import com.dams.receiptautofill.entity.AutofillRead;
import com.dams.receiptautofill.entity.AutofillStatus;
import com.dams.receiptautofill.repository.AutofillReadRepository;
import com.dams.vehicle.entity.Vehicle;
import com.dams.vehicle.repository.VehicleRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Receipt auto-fill trial (rev 107): read an Eicher invoice PDF for the Cashier's New Receipt and say which records it
 * matches. It never creates or changes a customer, vehicle, job card or receipt — the receipt form does that when the
 * cashier saves. The only thing written is the trial log.
 */
@Service
public class ReceiptAutofillService {

    /** Field names the popup may report as changed. */
    private static final Set<String> FIELDS = Set.of("customerName", "phone", "vehicleNo", "chassisNo", "gstNo", "jobCardNo",
        "invoiceNo", "invoiceAmount", "claimType");

    private final OrganizationRepository orgRepo;
    private final BranchScope branchScope;
    private final BranchRepository branchRepo;
    private final InvoiceExtractService extractService;
    private final AutofillReadRepository reads;
    private final VehicleRepository vehicleRepo;
    private final CustomerRepository customerRepo;
    private final CustomerService customerService;
    private final JobCardRepository jobCardRepo;
    private final JobCardService jobCardService;
    private final ReceiveDocumentRepository receiptRepo;
    private final ClaimCloseRepository claimCloseRepo;

    public ReceiptAutofillService(OrganizationRepository orgRepo, BranchScope branchScope, BranchRepository branchRepo,
                                  InvoiceExtractService extractService, AutofillReadRepository reads, VehicleRepository vehicleRepo,
                                  CustomerRepository customerRepo, CustomerService customerService, JobCardRepository jobCardRepo,
                                  JobCardService jobCardService, ReceiveDocumentRepository receiptRepo,
                                  ClaimCloseRepository claimCloseRepo) {
        this.orgRepo = orgRepo;
        this.branchScope = branchScope;
        this.branchRepo = branchRepo;
        this.extractService = extractService;
        this.reads = reads;
        this.vehicleRepo = vehicleRepo;
        this.customerRepo = customerRepo;
        this.customerService = customerService;
        this.jobCardRepo = jobCardRepo;
        this.jobCardService = jobCardService;
        this.receiptRepo = receiptRepo;
        this.claimCloseRepo = claimCloseRepo;
    }

    public boolean enabled() {
        return orgRepo.findById(TenantContext.requireOrgId()).map(Organization::isReceiptAutofillEnabled).orElse(false);
    }

    public ReadResult read(MultipartFile file) {
        Long branchId = requireEnabledAtHomeBranch();
        AutofillRead log = new AutofillRead();
        log.setOrgId(TenantContext.requireOrgId());
        log.setBranchId(branchId);
        log.setUserId(branchScope.currentUserId());
        String name = file == null || file.getOriginalFilename() == null ? "invoice.pdf" : file.getOriginalFilename();
        log.setFileName(name.length() > 255 ? name.substring(0, 255) : name);
        InvoiceExtractResponse r;
        try {
            r = extractService.extract(file);
        } catch (RuntimeException e) {
            fail(log, e instanceof DamsException ? e.getMessage() : "The PDF could not be read");
            throw e;
        }
        Fields fields = AutofillMapper.map(r);
        log.setDocumentType(r.documentType());
        log.setChecksPassed(r.checksPassed());
        log.setChecksTotal(r.checksTotal());
        if (AutofillMapper.isEmpty(fields)) {
            String message = "This does not look like an Eicher invoice or claim, so nothing was read. Type the receipt as usual.";
            fail(log, message);
            throw DamsException.badRequest(message);
        }
        log.setStatus(AutofillStatus.READ);
        log = reads.save(log);
        return new ReadResult(log.getId(), r.documentType(), r.documentLabel(), fields, r.checksPassed(), r.checksTotal(),
            r.problems());
    }

    public MatchResult match(MatchRequest req) {
        Long orgId = TenantContext.requireOrgId();
        Long home = requireEnabledAtHomeBranch();

        VehicleMatch vehicle = null;
        String number = Vehicle.normalise(req.vehicleNo());
        if (number != null && !number.isBlank()) {
            Vehicle v = vehicleRepo.findByOrgIdAndVehicleNo(orgId, number).orElse(null);
            Customer owner = v == null ? null : customerRepo.findByIdAndOrgId(v.getCustomerId(), orgId).orElse(null);
            if (owner != null) {
                vehicle = new VehicleMatch(v.getId(), v.getVehicleNo(), owner.getId(), owner.getName(), owner.getPhone(),
                    owner.getGstNo(), sameName(req.customerName(), owner.getName()));
            }
        }

        // The vehicle settles who the customer is; otherwise offer same-mobile and like-named customers to choose from.
        Map<Long, Candidate> candidates = new LinkedHashMap<>();
        if (vehicle == null) {
            addCandidates(candidates, req.phone(), "MOBILE", req.customerName());
            addCandidates(candidates, req.customerName(), "NAME", req.customerName());
        }

        JobCardSearchHit jobCard = null;
        String note = null;
        String jc = trim(req.jobCardNo());
        if (jc != null) {
            for (JobCardSearchHit hit : jobCardService.search(jc, null, null)) {
                if (hit.dbmId() != null && hit.dbmId().trim().equalsIgnoreCase(jc) && home.equals(hit.branchId())) {
                    if (claimCloseRepo.existsByOrgIdAndJobCardId(orgId, hit.id())) {
                        note = hit.reference() + " already has this number and its claim is closed, so no receipt can be added to it.";
                    } else {
                        jobCard = hit;
                    }
                    break;
                }
            }
            if (jobCard == null && note == null) {
                note = jobCardRepo.findByOrgIdAndDbmId(orgId, jc).stream().filter(c -> !home.equals(c.getBranchId())).findFirst()
                    .map(c -> "This job card number is already on a job at " + branchCode(orgId, c.getBranchId()) + ".")
                    .orElse(null);
            }
        }

        return new MatchResult(vehicle, List.copyOf(candidates.values()), jobCard, note, invoiceOn(orgId, trim(req.invoiceNo())));
    }

    public void outcome(Long readId, Outcome outcome) {
        requireEnabledAtHomeBranch();
        AutofillRead log = reads.findByIdAndOrgId(readId, TenantContext.requireOrgId())
            .filter(r -> branchScope.currentUserId().equals(r.getUserId()))
            .orElseThrow(() -> DamsException.notFound("Auto-fill read", readId));
        log.setStatus(outcome.confirmed() ? AutofillStatus.CONFIRMED : AutofillStatus.SKIPPED);
        String changed = !outcome.confirmed() || outcome.changed() == null ? "" :
            String.join(",", outcome.changed().stream().filter(FIELDS::contains).distinct().toList());
        log.setChangedFields(changed.isEmpty() ? null : changed);
        reads.save(log);
    }

    /** Super Admin: how the trial is going for one organization. */
    public Stats stats(Long orgId) {
        long changed = reads.countByOrgIdAndStatusAndChangedFieldsIsNotNull(orgId, AutofillStatus.CONFIRMED);
        return new Stats(reads.countByOrgId(orgId), reads.countByOrgIdAndStatus(orgId, AutofillStatus.FAILED),
            reads.countByOrgIdAndStatus(orgId, AutofillStatus.CONFIRMED) - changed, changed,
            reads.countByOrgIdAndStatus(orgId, AutofillStatus.SKIPPED));
    }

    // --- helpers ---

    private Long requireEnabledAtHomeBranch() {
        if (!enabled()) {
            throw DamsException.forbidden("Receipt auto-fill is not turned on for your organization");
        }
        Long home = branchScope.creatingBranchIdOrNull();
        if (home == null) {
            throw DamsException.badRequest("Your account has no home branch — ask an Owner to set one");
        }
        return home;
    }

    private void fail(AutofillRead log, String message) {
        log.setStatus(AutofillStatus.FAILED);
        log.setErrorMessage(message == null || message.length() <= 500 ? message : message.substring(0, 500));
        reads.save(log);
    }

    private void addCandidates(Map<Long, Candidate> into, String q, String matchedOn, String invoiceName) {
        String text = trim(q);
        if (text == null || text.length() < 3) {
            return;
        }
        for (CustomerResponse c : customerService.search(text)) {
            if (into.size() >= 5) {
                return;
            }
            into.putIfAbsent(c.id(), new Candidate(c.id(), c.name(), c.phone() != null ? c.phone() : c.lastContactPhone(),
                c.gstNo(), matchedOn, sameName(invoiceName, c.name())));
        }
    }

    private List<String> invoiceOn(Long orgId, String invoiceNo) {
        List<String> out = new ArrayList<>();
        if (invoiceNo == null) {
            return out;
        }
        for (JobCard card : jobCardRepo.findByOrgIdAndInvoiceNoIgnoreCase(orgId, invoiceNo)) {
            for (ReceiveDocument d : receiptRepo.findByOrgIdAndJobCardIdOrderByCreatedAtDesc(orgId, card.getId())) {
                if (d.getWorkflowStatus() != WorkflowStatus.REJECTED) {
                    out.add(d.getDocumentNo() != null ? d.getDocumentNo()
                        : "a draft at " + branchCode(orgId, d.getBranchId()));
                }
            }
        }
        return out;
    }

    private String branchCode(Long orgId, Long branchId) {
        return branchRepo.findByIdAndOrgId(branchId, orgId).map(Branch::getCode).orElse("another branch");
    }

    private static boolean sameName(String a, String b) {
        return a != null && b != null && squash(a).equals(squash(b));
    }

    private static String squash(String s) {
        return s.trim().replaceAll("\\s+", " ").toLowerCase();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
