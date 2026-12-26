package com.dams.receiptautofill;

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
import com.dams.jobcard.repository.ClaimCloseRepository;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.jobcard.service.JobCardService;
import com.dams.organization.entity.Organization;
import com.dams.organization.repository.OrganizationRepository;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receiptautofill.dto.AutofillDtos.MatchRequest;
import com.dams.receiptautofill.dto.AutofillDtos.MatchResult;
import com.dams.receiptautofill.dto.AutofillDtos.Outcome;
import com.dams.receiptautofill.entity.AutofillRead;
import com.dams.receiptautofill.entity.AutofillStatus;
import com.dams.receiptautofill.repository.AutofillReadRepository;
import com.dams.receiptautofill.service.ReceiptAutofillService;
import com.dams.vehicle.entity.Vehicle;
import com.dams.vehicle.repository.VehicleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Receipt auto-fill trial (rev 107): the flag, the trial log and what the values match. */
class ReceiptAutofillServiceTest {

    private static final long ORG = 1L, HOME = 12L, OTHER = 13L, CASHIER = 7L;

    private final OrganizationRepository orgRepo = mock(OrganizationRepository.class);
    private final BranchScope branchScope = mock(BranchScope.class);
    private final BranchRepository branchRepo = mock(BranchRepository.class);
    private final InvoiceExtractService extract = mock(InvoiceExtractService.class);
    private final AutofillReadRepository reads = mock(AutofillReadRepository.class);
    private final VehicleRepository vehicleRepo = mock(VehicleRepository.class);
    private final CustomerRepository customerRepo = mock(CustomerRepository.class);
    private final CustomerService customers = mock(CustomerService.class);
    private final JobCardRepository jobCardRepo = mock(JobCardRepository.class);
    private final JobCardService jobCards = mock(JobCardService.class);
    private final ReceiveDocumentRepository receipts = mock(ReceiveDocumentRepository.class);
    private final ClaimCloseRepository claimCloses = mock(ClaimCloseRepository.class);
    private final Organization org = new Organization();

    private final ReceiptAutofillService service = new ReceiptAutofillService(orgRepo, branchScope, branchRepo, extract, reads,
        vehicleRepo, customerRepo, customers, jobCardRepo, jobCards, receipts, claimCloses);

    private final MockMultipartFile pdf = new MockMultipartFile("file", "inv.pdf", "application/pdf", "%PDF-".getBytes());

    @BeforeEach
    void setUp() {
        TenantContext.setOrgId(ORG);
        org.setReceiptAutofillEnabled(true);
        when(orgRepo.findById(ORG)).thenReturn(Optional.of(org));
        when(branchScope.creatingBranchIdOrNull()).thenReturn(HOME);
        when(branchScope.currentUserId()).thenReturn(CASHIER);
        when(reads.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static InvoiceExtractResponse invoice(List<InvoiceExtractResponse.Field> header) {
        return new InvoiceExtractResponse("inv.pdf", "TAX_INVOICE", "Tax invoice", header, List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), 3, 3);
    }

    @Test
    void withTheFlagOff_nothingIsReadOrLogged() {
        org.setReceiptAutofillEnabled(false);

        assertThat(service.enabled()).isFalse();
        assertThatThrownBy(() -> service.read(pdf)).isInstanceOf(DamsException.class).hasMessageContaining("not turned on");
        verify(extract, never()).extract(any());
        verify(reads, never()).save(any());
    }

    @Test
    void aPdfThatIsNotAnInvoiceIsRefusedAndLoggedAsFailed() {
        when(extract.extract(any())).thenReturn(invoice(List.of()));

        assertThatThrownBy(() -> service.read(pdf)).hasMessageContaining("does not look like an Eicher invoice");

        ArgumentCaptor<AutofillRead> log = ArgumentCaptor.forClass(AutofillRead.class);
        verify(reads).save(log.capture());
        assertThat(log.getValue().getStatus()).isEqualTo(AutofillStatus.FAILED);
        assertThat(log.getValue().getBranchId()).isEqualTo(HOME);
    }

    @Test
    void aGoodReadIsLoggedAndReturned() {
        when(extract.extract(any())).thenReturn(invoice(List.of(new InvoiceExtractResponse.Field("Invoice No.", "771"),
            new InvoiceExtractResponse.Field("Customer", "Sample Person"))));

        var result = service.read(pdf);

        assertThat(result.fields().invoiceNo()).isEqualTo("771");
        assertThat(result.fields().customerName()).isEqualTo("Sample Person");
    }

    @Test
    void aVehicleOnRecordSettlesTheCustomer_andSaysWhenTheNameDiffers() {
        Vehicle v = new Vehicle();
        v.setId(5L);
        v.setCustomerId(40L);
        v.setVehicleNo("OD00AA0001");
        Customer owner = new Customer();
        owner.setId(40L);
        owner.setName("Ramesh Traders");
        when(vehicleRepo.findByOrgIdAndVehicleNo(ORG, "OD00AA0001")).thenReturn(Optional.of(v));
        when(customerRepo.findByIdAndOrgId(40L, ORG)).thenReturn(Optional.of(owner));

        MatchResult same = service.match(new MatchRequest("  ramesh   traders ", null, "OD 00 AA 0001", null, null));
        MatchResult other = service.match(new MatchRequest("Suresh", "9000000001", "OD00AA0001", null, null));

        assertThat(same.vehicle().sameName()).isTrue();
        assertThat(other.vehicle().sameName()).isFalse();
        assertThat(other.candidates()).isEmpty();
        verify(customers, never()).search(any());
    }

    @Test
    void withoutAVehicleMatch_sameMobileAndLikeNameAreOffered_once() {
        CustomerResponse c = new CustomerResponse(40L, "Ramesh Traders", "9000000001", List.of(), Instant.now(), null, null, null);
        when(customers.search("9000000001")).thenReturn(List.of(c));
        when(customers.search("Ramesh")).thenReturn(List.of(c));

        MatchResult r = service.match(new MatchRequest("Ramesh", "9000000001", null, null, null));

        assertThat(r.candidates()).singleElement().satisfies(m -> {
            assertThat(m.matchedOn()).isEqualTo("MOBILE");
            assertThat(m.sameName()).isFalse();
        });
    }

    @Test
    void aJobCardAtTheCashiersBranchIsOffered_oneElsewhereIsOnlyMentioned() {
        JobCardSearchHit here = new JobCardSearchHit(9L, "OOR-JC-9", HOME, "OOR", 40L, "Ramesh", null, null, "4010000000", null, 1L,
            Instant.now(), List.of(), false);
        when(jobCards.search("4010000000", null, null)).thenReturn(List.of(here));
        assertThat(service.match(new MatchRequest(null, null, null, "4010000000", null)).jobCard()).isEqualTo(here);

        JobCard away = new JobCard();
        away.setBranchId(OTHER);
        Branch ooj = new Branch();
        ooj.setCode("OOJ");
        when(jobCards.search("4010000001", null, null)).thenReturn(List.of());
        when(jobCardRepo.findByOrgIdAndDbmId(ORG, "4010000001")).thenReturn(List.of(away));
        when(branchRepo.findByIdAndOrgId(OTHER, ORG)).thenReturn(Optional.of(ooj));

        MatchResult r = service.match(new MatchRequest(null, null, null, "4010000001", null));

        assertThat(r.jobCard()).isNull();
        assertThat(r.jobCardNote()).contains("OOJ");
    }

    @Test
    void theOutcomeKeepsOnlyKnownFieldNames_andOnlyForTheCashierWhoReadIt() {
        AutofillRead log = new AutofillRead();
        log.setUserId(CASHIER);
        when(reads.findByIdAndOrgId(3L, ORG)).thenReturn(Optional.of(log));

        service.outcome(3L, new Outcome(true, List.of("phone", "phone", "drop table", "gstNo")));

        assertThat(log.getStatus()).isEqualTo(AutofillStatus.CONFIRMED);
        assertThat(log.getChangedFields()).isEqualTo("phone,gstNo");

        log.setUserId(99L);
        assertThatThrownBy(() -> service.outcome(3L, new Outcome(false, List.of()))).isInstanceOf(DamsException.class);
    }
}
