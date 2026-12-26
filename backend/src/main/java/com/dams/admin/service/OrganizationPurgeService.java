package com.dams.admin.service;

import com.dams.attachment.repository.AttachmentRepository;
import com.dams.audit.repository.AuditEventRepository;
import com.dams.branch.repository.BranchRepository;
import com.dams.branch.repository.DocumentSequenceRepository;
import com.dams.cash.repository.BranchCashOpeningRepository;
import com.dams.cash.repository.CashDayCloseRepository;
import com.dams.cash.repository.CashDocumentRepository;
import com.dams.customer.repository.CustomerRepository;
import com.dams.expense.repository.ExpenseDocumentRepository;
import com.dams.expense.repository.ExpenseLineRepository;
import com.dams.jobcard.repository.ClaimCloseRepository;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.masters.service.MastersService;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receive.repository.SettlementLineRepository;
import com.dams.receiver.repository.ReceiverRepository;
import com.dams.invoiceextract.repository.ExtractedInvoiceRepository;
import com.dams.receiptautofill.repository.AutofillReadRepository;
import com.dams.spareparts.service.SparePartsPurgeService;
import com.dams.user.repository.AppUserRepository;
import com.dams.vehicle.repository.VehicleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hard-deletes every row belonging to one organization, in FK-safe order. Super Admin
 * only — lives in the admin package because it is one of the few operations that
 * deliberately reaches across the org boundary. See AGENT.md multi-tenancy.
 *
 * DAMS's general rule is deactivate-never-delete; this is the exception, for removing a
 * dealership that was onboarded by mistake. Once transactional documents exist (Stage 4+),
 * {@link com.dams.admin.service.AdminOrgService#deleteOrganization} guards against
 * deleting an org that has any.
 */
@Service
public class OrganizationPurgeService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationPurgeService.class);

    private final AppUserRepository userRepo;
    private final DocumentSequenceRepository documentSequenceRepo;
    private final MastersService mastersService;
    private final ReceiverRepository receiverRepo;
    private final BranchRepository branchRepo;
    private final JobCardRepository jobCardRepo;
    private final AuditEventRepository auditEventRepo;
    private final VehicleRepository vehicleRepo;
    private final CustomerRepository customerRepo;
    private final AttachmentRepository attachmentRepo;
    private final SettlementLineRepository settlementLineRepo;
    private final ClaimCloseRepository claimCloseRepo;
    private final ReceiveDocumentRepository receiveDocumentRepo;
    private final ExpenseLineRepository expenseLineRepo;
    private final ExpenseDocumentRepository expenseDocumentRepo;
    private final CashDocumentRepository cashDocumentRepo;
    private final CashDayCloseRepository cashDayCloseRepo;
    private final BranchCashOpeningRepository branchCashOpeningRepo;
    private final SparePartsPurgeService sparePartsPurge;
    private final ExtractedInvoiceRepository extractedInvoiceRepo;
    private final AutofillReadRepository autofillReadRepo;

    public OrganizationPurgeService(AppUserRepository userRepo,
                                    DocumentSequenceRepository documentSequenceRepo,
                                    MastersService mastersService,
                                    ReceiverRepository receiverRepo,
                                    BranchRepository branchRepo,
                                    JobCardRepository jobCardRepo,
                                    AuditEventRepository auditEventRepo,
                                    VehicleRepository vehicleRepo,
                                    CustomerRepository customerRepo,
                                    AttachmentRepository attachmentRepo,
                                    SettlementLineRepository settlementLineRepo,
                                    ClaimCloseRepository claimCloseRepo,
                                    ReceiveDocumentRepository receiveDocumentRepo,
                                    ExpenseLineRepository expenseLineRepo,
                                    ExpenseDocumentRepository expenseDocumentRepo,
                                    CashDocumentRepository cashDocumentRepo,
                                    CashDayCloseRepository cashDayCloseRepo,
                                    BranchCashOpeningRepository branchCashOpeningRepo,
                                    SparePartsPurgeService sparePartsPurge,
                                    ExtractedInvoiceRepository extractedInvoiceRepo,
                                    AutofillReadRepository autofillReadRepo) {
        this.userRepo = userRepo;
        this.documentSequenceRepo = documentSequenceRepo;
        this.mastersService = mastersService;
        this.receiverRepo = receiverRepo;
        this.branchRepo = branchRepo;
        this.jobCardRepo = jobCardRepo;
        this.auditEventRepo = auditEventRepo;
        this.vehicleRepo = vehicleRepo;
        this.customerRepo = customerRepo;
        this.attachmentRepo = attachmentRepo;
        this.settlementLineRepo = settlementLineRepo;
        this.claimCloseRepo = claimCloseRepo;
        this.receiveDocumentRepo = receiveDocumentRepo;
        this.expenseLineRepo = expenseLineRepo;
        this.expenseDocumentRepo = expenseDocumentRepo;
        this.cashDocumentRepo = cashDocumentRepo;
        this.cashDayCloseRepo = cashDayCloseRepo;
        this.branchCashOpeningRepo = branchCashOpeningRepo;
        this.sparePartsPurge = sparePartsPurge;
        this.extractedInvoiceRepo = extractedInvoiceRepo;
        this.autofillReadRepo = autofillReadRepo;
    }

    /**
     * True once the org has any transactional documents (plan.md rev7: deleting such an
     * org must be refused — purge is only for mis-onboarded orgs with no live money).
     * Masters/branches/users alone do not count.
     */
    @Transactional(readOnly = true)
    public boolean hasTransactionalData(long orgId) {
        return receiveDocumentRepo.existsByOrgId(orgId)
            || expenseDocumentRepo.existsByOrgId(orgId)
            || cashDocumentRepo.existsByOrgId(orgId)
            || jobCardRepo.existsByOrgId(orgId)
            || claimCloseRepo.existsByOrgId(orgId)
            || sparePartsPurge.hasData(orgId);   // stock history is live data too (rev 94)
    }

    /**
     * Deletes all child rows of the org. The organization row itself is deleted by the caller.
     * Order matters (all FKs are ON DELETE RESTRICT unless noted):
     *   - job cards reference branch / customer / vehicle / masters, so they go first;
     *   - audit events reference app_user ON DELETE SET NULL — order-independent, cleared early;
     *   - users (and their branch-access rows, via ON DELETE CASCADE) and document sequences
     *     reference branches, so before branches;
     *   - vehicles reference customers, so before customers;
     *   - masters, receivers, customers and branches reference the org, so before it.
     */
    @Transactional
    public void purgeChildren(long orgId) {
        // Receive side first — attachments, then lines, then claim closes + documents,
        // all before the job cards they hang off. (Stored attachment blobs are left to
        // storage lifecycle rules; purge is a rare Super-Admin action on mis-onboarded orgs.)
        autofillReadRepo.deleteByOrgId(orgId);           // receipt auto-fill trial log (rev 107) — points at branch and user
        extractedInvoiceRepo.deleteByOrgId(orgId);       // saved invoices from the Extract tool (rev 102) — nothing else points at them
        long attachments = attachmentRepo.deleteByOrgId(orgId);
        long settlementLines = settlementLineRepo.deleteByOrgId(orgId);
        long claimCloses = claimCloseRepo.deleteByOrgId(orgId);
        long receiveDocuments = receiveDocumentRepo.deleteByOrgId(orgId);
        long expenseLines = expenseLineRepo.deleteByOrgId(orgId);
        long expenseDocuments = expenseDocumentRepo.deleteByOrgId(orgId);
        long cashDocuments = cashDocumentRepo.deleteByOrgId(orgId);
        long cashDayCloses = cashDayCloseRepo.deleteByOrgId(orgId);
        long cashOpenings = branchCashOpeningRepo.deleteByOrgId(orgId);

        // Spare Parts rows reference branches and the org, so they go before both (rev 94).
        sparePartsPurge.purge(orgId);

        long jobCards = jobCardRepo.deleteByOrgId(orgId);
        long auditEvents = auditEventRepo.deleteByOrgId(orgId);
        long users = userRepo.deleteByOrganization_Id(orgId);
        long seqs = documentSequenceRepo.deleteByOrgId(orgId);
        mastersService.purgeOrg(orgId);
        long vehicles = vehicleRepo.deleteByOrgId(orgId);
        long customers = customerRepo.deleteByOrgId(orgId);
        long receivers = receiverRepo.deleteByOrgId(orgId);
        long branches = branchRepo.deleteByOrgId(orgId);

        log.info("Org purge: orgId={} deleted attachments={} settlementLines={} claimCloses={} "
                + "receiveDocuments={} expenseLines={} expenseDocuments={} cashDocuments={} cashDayCloses={} "
                + "cashOpenings={} jobCards={} auditEvents={} users={} branches={} customers={} vehicles={} "
                + "receivers={} sequences={} + all masters",
            orgId, attachments, settlementLines, claimCloses, receiveDocuments, expenseLines, expenseDocuments,
            cashDocuments, cashDayCloses, cashOpenings, jobCards, auditEvents, users, branches, customers,
            vehicles, receivers, seqs);
    }
}
