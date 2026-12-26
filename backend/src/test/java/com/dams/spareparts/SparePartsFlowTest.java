package com.dams.spareparts;

import com.dams.audit.service.AuditService;
import com.dams.branch.entity.Branch;
import com.dams.branch.repository.BranchRepository;
import com.dams.common.exception.DamsException;
import com.dams.common.security.ActingDetails;
import com.dams.config.TenantContext;
import com.dams.organization.entity.Organization;
import com.dams.organization.repository.OrganizationRepository;
import com.dams.spareparts.dto.SparePartsDtos.AccessInfo;
import com.dams.spareparts.dto.SparePartsDtos.ActionResult;
import com.dams.spareparts.dto.SparePartsDtos.AddPartRequest;
import com.dams.spareparts.service.SparePartsLineService;
import com.dams.spareparts.service.SparePartsFloatService;
import com.dams.spareparts.entity.PartType;
import com.dams.spareparts.entity.PartQuality;
import com.dams.spareparts.dto.SparePartsDtos.ReclassifyRequest;
import com.dams.spareparts.dto.SparePartsDtos.FloatRow;
import com.dams.spareparts.dto.SparePartsDtos.FloatReturnRequest;
import com.dams.spareparts.dto.SparePartsDtos.FloatIssueRequest;
import com.dams.spareparts.dto.SparePartsDtos.BinChangeRequest;
import com.dams.spareparts.dto.SparePartsDtos.BillRequest;
import com.dams.spareparts.dto.SparePartsDtos.CorrectRequest;
import com.dams.spareparts.dto.SparePartsDtos.StockPage;
import com.dams.spareparts.dto.SparePartsDtos.PartCodeChange;
import com.dams.spareparts.dto.SparePartsDtos.TransferCostCreate;
import com.dams.spareparts.dto.SparePartsDtos.TransferCreate;
import com.dams.spareparts.dto.SparePartsDtos.TransferEdit;
import com.dams.spareparts.dto.SparePartsDtos.TransferUse;
import com.dams.spareparts.dto.SparePartsDtos.TransferRow;
import com.dams.spareparts.entity.InvRolePermission;
import com.dams.spareparts.entity.MovementType;
import com.dams.spareparts.entity.TransferStatus;
import com.dams.spareparts.repository.InvJobCardLookupRepository;
import com.dams.spareparts.repository.InvRolePermissionRepository;
import com.dams.spareparts.service.SparePartsAccess;
import com.dams.spareparts.service.SparePartsPartIdService;
import com.dams.spareparts.service.SparePartsPermissionService;
import com.dams.spareparts.service.SparePartsStockService;
import com.dams.spareparts.service.SparePartsTransferService;
import com.dams.spareparts.service.StockLedgerService;
import com.dams.user.entity.AppUser;
import com.dams.user.entity.Role;
import com.dams.user.entity.UserBranchAccess;
import com.dams.user.repository.AppUserRepository;
import com.dams.user.repository.UserBranchAccessRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spare Parts end to end, through the REAL services (access gate, ledger, stock, requests, permission grid) with only the
 * database faked. The point of these tests is the rules: nobody acts outside their branch or their grid, a request moves
 * stock only when Sent and Received, and the ledger always adds up to the quantities.
 */
class SparePartsFlowTest {

    private static final long ORG = FakeInventory.ORG;
    private static final long OOJ = 10;
    private static final long OOB = 11;
    private static final long OOR = 12;

    private static final long OWNER = 1;
    private static final long MANAGER_ALL = 21;   // Inventory Manager at all three branches
    private static final long KEEPER_OOR = 30;
    private static final long KEEPER_OOJ = 31;

    private FakeInventory fake;
    private OrganizationRepository orgRepo;
    private AppUserRepository userRepo;
    private UserBranchAccessRepository branchAccessRepo;
    private BranchRepository branchRepo;
    private InvJobCardLookupRepository jobCardLookup;
    private final List<InvRolePermission> grid = new ArrayList<>();

    private Organization org;
    private SparePartsPermissionService permissionService;
    private SparePartsStockService stockService;
    private SparePartsTransferService transferService;
    private SparePartsPartIdService partIdService;
    private SparePartsLineService lineService;
    private SparePartsFloatService floatService;

    @BeforeEach
    void setUp() {
        fake = new FakeInventory();
        orgRepo = mock(OrganizationRepository.class);
        userRepo = mock(AppUserRepository.class);
        branchAccessRepo = mock(UserBranchAccessRepository.class);
        branchRepo = mock(BranchRepository.class);
        jobCardLookup = mock(InvJobCardLookupRepository.class);
        InvRolePermissionRepository permissionRepo = mock(InvRolePermissionRepository.class);

        org = new Organization("Ooriba test");
        org.setSparePartsEnabled(true);
        when(orgRepo.findById(ORG)).thenReturn(Optional.of(org));
        when(branchRepo.findByOrgIdOrderByCodeAsc(ORG)).thenReturn(List.of(branch(OOB, "OOB"), branch(OOJ, "OOJ"), branch(OOR, "OOR")));
        for (long id : new long[]{OOJ, OOB, OOR}) {
            when(branchRepo.findByIdAndOrgId(id, ORG)).thenReturn(Optional.of(branch(id, id == OOJ ? "OOJ" : id == OOB ? "OOB" : "OOR")));
        }
        when(permissionRepo.findByOrgIdAndRole(anyLong(), anyString())).thenAnswer(inv ->
            grid.stream().filter(r -> r.getRole().equals(inv.getArgument(1))).toList());
        when(permissionRepo.save(any(InvRolePermission.class))).thenAnswer(inv -> {
            InvRolePermission row = inv.getArgument(0);
            if (!grid.contains(row)) {
                grid.add(row);
            }
            return row;
        });

        permissionService = new SparePartsPermissionService(permissionRepo, mock(AuditService.class));
        SparePartsAccess access = new SparePartsAccess(orgRepo, userRepo, branchAccessRepo, branchRepo, permissionService);
        StockLedgerService ledger = new StockLedgerService(fake.stockRepo, fake.movementRepo);
        stockService = new SparePartsStockService(access, branchRepo, userRepo, fake.partRepo, fake.stockRepo,
            fake.movementRepo, fake.transferRepo, jobCardLookup, ledger, fake.partCodes, fake.floatRepo);
        transferService = new SparePartsTransferService(access, branchRepo, userRepo, fake.partRepo,
            fake.transferRepo, ledger, fake.movementRepo, fake.costRepo, fake.eventRepo, fake.partCodes, stockService);
        partIdService = new SparePartsPartIdService(access, fake.partRepo, fake.historyRepo, userRepo, fake.partCodes);
        lineService = new SparePartsLineService(access, stockService, branchRepo, userRepo, fake.stockRepo, fake.binRepo, ledger);
        floatService = new SparePartsFloatService(access, stockService, branchRepo, userRepo, fake.partRepo, fake.floatRepo, ledger);
        TenantContext.setOrgId(ORG);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    // --- the happy path: ask, send, receive ---

    @Test
    void aRequest_movesStockOnlyWhenSentAndWhenReceived_andTheLedgerAlwaysAddsUp() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);

        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, "4010614834", "urgent", null, null));
        assertThat(asked.status()).isEqualTo(TransferStatus.REQUESTED);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(3);      // asking changes nothing

        loginKeeper(KEEPER_OOJ, OOJ);
        TransferRow sent = transferService.send(asked.id(), null);
        assertThat(sent.status()).isEqualTo(TransferStatus.SENT);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(2);      // the part left OOJ at Sent
        assertThat(fake.quantity(OOR, part)).isZero();          // ...and has not reached OOR yet
        assertThat(stockService.search("IA309072", null, false, null).rows().get(0).inTransit()).isEqualTo(1);

        loginKeeper(KEEPER_OOR, OOR);
        TransferRow received = transferService.receive(asked.id());
        assertThat(received.status()).isEqualTo(TransferStatus.RECEIVED);
        assertThat(fake.quantity(OOR, part)).isEqualTo(1);
        assertThat(stockService.search("IA309072", null, false, null).rows().get(0).inTransit()).isZero();

        fake.assertLedgerAddsUp();
        assertThat(fake.ledger).extracting(m -> m.getMovementType())
            .containsExactly(MovementType.MANUAL_ADD, MovementType.TRANSFER_OUT, MovementType.TRANSFER_IN);
        assertThat(fake.ledger.get(1).getReference()).isEqualTo(sent.requestNo());
    }

    @Test
    void sendingTheSameRequestTwice_isRefused_andStockMovesOnce() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);

        assertThatThrownBy(() -> transferService.send(asked.id(), null))
            .isInstanceOf(DamsException.class).hasMessageContaining("SENT");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(2);
        fake.assertLedgerAddsUp();
    }

    @Test
    void aRequest_cannotAskForMoreThanTheSupplierHolds() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 1);
        loginKeeper(KEEPER_OOR, OOR);

        assertThatThrownBy(() -> transferService.create(new TransferCreate(OOJ, OOR, part, 2, null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("OOJ holds 1");
    }

    @Test
    void theSupplier_canSendLessThanAskedFor_butNeverMore() {
        long part = managerAddsPart("MF450155", "Plain washer", OOJ, 10);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 4, null, null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);

        assertThatThrownBy(() -> transferService.send(asked.id(), 5)).isInstanceOf(DamsException.class);
        TransferRow sent = transferService.send(asked.id(), 3);

        assertThat(sent.qtySent()).isEqualTo(3);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(7);
    }

    @Test
    void aDeclinedRequest_changesNoStock_andNeedsAReason() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);

        TransferRow declined = transferService.decline(asked.id(), "Reserved for a customer");

        assertThat(declined.status()).isEqualTo(TransferStatus.DECLINED);
        assertThat(declined.declineReason()).isEqualTo("Reserved for a customer");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(3);
    }

    @Test
    void onlyTheSupplierCanSend_andOnlyTheRequesterCanReceive() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));

        // the requester tries to send it to themselves
        assertForbidden(() -> transferService.send(asked.id(), null), "own branch");
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);
        // the supplier tries to mark it received on the requester's behalf
        assertForbidden(() -> transferService.receive(asked.id()), "own branch");
    }

    // --- billing a part to a job card ---

    @Test
    void billingAPart_reducesTheBranchStock_andRecordsTheJobCard() {
        long part = managerAddsPart("MF450155", "Plain washer", OOB, 10);
        loginKeeper(KEEPER_OOJ, OOB);

        ActionResult result = stockService.bill(new BillRequest(OOB, part, 4, "4010615068", "od 02 ab 1234", null, null, null));

        assertThat(result.quantityAfter()).isEqualTo(6);
        assertThat(fake.ledger.get(1).getReference()).isEqualTo("4010615068");
        assertThat(fake.ledger.get(1).getVehicleNo()).isEqualTo("OD02AB1234");
        assertThat(fake.ledger.get(1).getQtyChange()).isEqualTo(-4);
        fake.assertLedgerAddsUp();
    }

    @Test
    void billingAPart_toAClaimJobCardInDams_isRefused_andStockIsUntouched() {
        long part = managerAddsPart("MF450155", "Plain washer", OOB, 10);
        when(jobCardLookup.countClaimJobCards(ORG, "4010615068")).thenReturn(1L);
        loginKeeper(KEEPER_OOJ, OOB);

        assertThatThrownBy(() -> stockService.bill(new BillRequest(OOB, part, 4, "4010615068", null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("claim job card");
        assertThat(fake.quantity(OOB, part)).isEqualTo(10);
    }

    @Test
    void billingAPart_acceptsAJobCardNumberDamsDoesNotKnow_asTyped() {
        long part = managerAddsPart("MF450155", "Plain washer", OOB, 10);
        loginKeeper(KEEPER_OOJ, OOB);

        // Excel shows 4010615068 as 4.010615068E9; the typed number is cleaned to plain digits
        ActionResult result = stockService.bill(new BillRequest(OOB, part, 1, "4.010615068E9", null, null, null, null));

        assertThat(result.quantityAfter()).isEqualTo(9);
        assertThat(fake.ledger.get(1).getReference()).isEqualTo("4010615068");
    }

    @Test
    void billingMoreThanTheBranchHolds_isRefusedWithTheNumbers() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOB, 1);
        loginKeeper(KEEPER_OOJ, OOB);

        assertThatThrownBy(() -> stockService.bill(new BillRequest(OOB, part, 2, "4010614834", null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("OOB holds 1").hasMessageContaining("2 cannot be billed");
        assertThat(fake.quantity(OOB, part)).isEqualTo(1);
    }

    // --- who may do what ---

    @Test
    void aStoreKeeper_canSeeEveryBranch_butActOnlyAtTheirOwn() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);

        StockPage page = stockService.search("IA309072", null, false, null);
        assertThat(page.rows()).hasSize(1);                                    // sees OOJ's stock
        assertForbidden(() -> stockService.bill(new BillRequest(OOJ, part, 1, "4010614834", null, null, null, null)), "your own branch");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(3);
    }

    @Test
    void theOwner_seesEverything_butIsViewOnly() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginOwner();

        assertThat(stockService.search("", null, false, null).rows()).hasSize(1);
        assertForbidden(() -> stockService.bill(new BillRequest(OOJ, part, 1, "4010614834", null, null, null, null)), "view-only");
        assertForbidden(() -> stockService.addPart(new AddPartRequest(OOJ, "X1", "Thing", null, null, 1, null, null)), "view-only");
    }

    @Test
    void theOwner_actingAsInventoryManagerAtOneBranch_canActThereAndNowhereElse() {
        long atOOB = managerAddsPart("MF450155", "Plain washer", OOB, 10);
        long atOOJ = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginActing(OWNER, Role.OWNER, Role.INVENTORY_MANAGER, OOB);

        stockService.bill(new BillRequest(OOB, atOOB, 1, "4010615068", null, null, null, null));

        assertThat(fake.quantity(OOB, atOOB)).isEqualTo(9);
        assertForbidden(() -> stockService.bill(new BillRequest(OOJ, atOOJ, 1, "4010614834", null, null, null, null)), "your own branch");
        assertThat(fake.ledger.get(fake.ledger.size() - 1).getActingRole()).isEqualTo("INVENTORY_MANAGER");
        fake.assertLedgerAddsUp();
    }

    @Test
    void aStoreKeeper_cannotCorrectAQuantity_untilTheOwnerTicksIt() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOR, 3);
        loginKeeper(KEEPER_OOR, OOR);
        assertForbidden(() -> stockService.correct(new CorrectRequest(OOR, part, 2, "Counted 2", null, null)), "Masters");

        // the Owner ticks "Correct a quantity" for Store Keeper
        loginOwner();
        permissionService.update(Map.of("STORE_KEEPER", Map.of("CORRECT_QTY", true)), OWNER);

        loginKeeper(KEEPER_OOR, OOR);
        ActionResult corrected = stockService.correct(new CorrectRequest(OOR, part, 2, "Counted 2", null, null));
        assertThat(corrected.quantityAfter()).isEqualTo(2);
        assertThat(fake.ledger.get(fake.ledger.size() - 1).getNote()).isEqualTo("Counted 2");
        fake.assertLedgerAddsUp();
    }

    @Test
    void anUntickedPermission_blocksTheActionOnTheServer_notJustTheButton() {
        long part = managerAddsPart("MF450155", "Plain washer", OOB, 10);
        loginOwner();
        permissionService.update(Map.of("STORE_KEEPER", Map.of("BILL_PART", false)), OWNER);

        loginKeeper(KEEPER_OOJ, OOB);
        assertForbidden(() -> stockService.bill(new BillRequest(OOB, part, 1, "4010615068", null, null, null, null)), "Masters");
        assertThat(fake.quantity(OOB, part)).isEqualTo(10);
    }

    @Test
    void theGrid_rejectsAnUnknownRoleOrPermission_insteadOfIgnoringIt() {
        loginOwner();

        assertThatThrownBy(() -> permissionService.update(Map.of("CASHIER", Map.of("BILL_PART", true)), OWNER))
            .isInstanceOf(DamsException.class).hasMessageContaining("not a Spare Parts role");
        assertThatThrownBy(() -> permissionService.update(Map.of("STORE_KEEPER", Map.of("BILL_PARTT", true)), OWNER))
            .isInstanceOf(DamsException.class).hasMessageContaining("not a Spare Parts permission");
    }

    @Test
    void aStoreKeeper_cannotOpenTheOwnerOnlyEndpoints() {
        loginKeeper(KEEPER_OOR, OOR);
        // requireOwner is what GET/PUT /permissions call first
        SparePartsAccess access = new SparePartsAccess(orgRepo, userRepo, branchAccessRepo, branchRepo, permissionService);

        assertThatThrownBy(access::requireOwner).isInstanceOf(DamsException.class).hasMessageContaining("Only the Owner");
    }

    // --- the switch ---

    @Test
    void whenTheModuleIsOff_everyActionIsRefused_evenForAValidRole() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        org.setSparePartsEnabled(false);
        loginKeeper(KEEPER_OOJ, OOJ);

        assertThatThrownBy(() -> stockService.search("", null, false, null))
            .isInstanceOf(DamsException.class).hasMessageContaining("not turned on");
        assertThatThrownBy(() -> stockService.bill(new BillRequest(OOJ, part, 1, "4010614834", null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("not turned on");
    }

    @Test
    void access_saysDisabled_forSuperAdminAndForAnOrgWithTheModuleOff_withoutThrowing() {
        SparePartsAccess access = new SparePartsAccess(orgRepo, userRepo, branchAccessRepo, branchRepo, permissionService);

        TenantContext.clear();                                    // Super Admin: no organization
        assertThat(access.describe().enabled()).isFalse();

        TenantContext.setOrgId(ORG);
        org.setSparePartsEnabled(false);
        loginKeeper(KEEPER_OOR, OOR);
        AccessInfo off = access.describe();
        assertThat(off.enabled()).isFalse();
        assertThat(off.branches()).isEmpty();
    }

    @Test
    void access_forAStoreKeeper_listsTheirBranchesAndTheDefaultPermissions() {
        SparePartsAccess access = new SparePartsAccess(orgRepo, userRepo, branchAccessRepo, branchRepo, permissionService);
        loginKeeper(KEEPER_OOR, OOR);

        AccessInfo info = access.describe();

        assertThat(info.enabled()).isTrue();
        assertThat(info.canView()).isTrue();
        assertThat(info.canSeeDashboard()).isFalse();
        assertThat(info.actBranchIds()).containsExactly(OOR);
        assertThat(info.permissions()).containsExactlyInAnyOrder("BILL_PART", "CHANGE_BIN", "FLOAT_ISSUE", "RAISE_REQUEST", "SEND_RECEIVE");
        assertThat(info.branches()).hasSize(3);
    }

    @Test
    void aCashier_hasNoAccessToSpareParts_evenWithTheModuleOn() {
        userAs(40, Role.CASHIER);
        authenticate(40, Role.CASHIER, Role.CASHIER, null);

        assertThatThrownBy(() -> stockService.search("", null, false, null))
            .isInstanceOf(DamsException.class).hasMessageContaining("cannot use Spare Parts");
        assertThat(new SparePartsAccess(orgRepo, userRepo, branchAccessRepo, branchRepo, permissionService).describe().canView()).isFalse();
    }

    // --- rev 100: editing a request ---

    @Test
    void theRequester_canEditEverythingButThePart_whileRequested_andEveryEditIsInTheHistory() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 5);
        stockService.addPart(new AddPartRequest(OOB, "IA309072", "Fender Assy RH", null, null, 4, null, null));
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, "first note", null, null));
        assertThat(asked.canEdit()).isTrue();
        assertThat(asked.canEditAll()).isTrue();

        TransferRow edited = transferService.edit(asked.id(),
            new TransferEdit(3, OOB, "4010614834", "changed note"));

        assertThat(edited.qtyRequested()).isEqualTo(3);
        assertThat(edited.fromBranchCode()).isEqualTo("OOB");
        assertThat(edited.jobCardNo()).isEqualTo("4010614834");
        assertThat(edited.note()).isEqualTo("changed note");
        assertThat(edited.partId()).isEqualTo(part);                       // the part is never editable
        assertThat(fake.events).hasSize(1);
        assertThat(fake.events.get(0).getDetail()).contains("Quantity 1 → 3").contains("OOJ → OOB").contains("Job card — → 4010614834");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(5);                 // editing never touches stock
        fake.assertLedgerAddsUp();
    }

    @Test
    void anEdit_cannotAskForMoreThanTheSupplierHolds_andChangingNothingIsRefused() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 2);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));

        assertThatThrownBy(() -> transferService.edit(asked.id(), new TransferEdit(5, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("OOJ holds 2");
        assertThatThrownBy(() -> transferService.edit(asked.id(), new TransferEdit(null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("Nothing was changed");
    }

    @Test
    void theSupplier_canChangeOnlyTheNote_andAfterSentOnlyTheNoteChangesForAnyone() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 2, "4010614834", null, null, null));

        loginKeeper(KEEPER_OOJ, OOJ);
        assertThatThrownBy(() -> transferService.edit(asked.id(), new TransferEdit(1, null, "4010614834", null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("Only the requesting branch");
        assertThat(transferService.edit(asked.id(), new TransferEdit(null, null, "4010614834", "will send Monday")).note())
            .isEqualTo("will send Monday");

        transferService.send(asked.id(), null);
        loginKeeper(KEEPER_OOR, OOR);
        assertThatThrownBy(() -> transferService.edit(asked.id(), new TransferEdit(1, null, "4010614834", "will send Monday")))
            .isInstanceOf(DamsException.class).hasMessageContaining("Only the requesting branch");
        assertThat(transferService.edit(asked.id(), new TransferEdit(null, null, "4010614834", "bus 6pm")).note()).isEqualTo("bus 6pm");

        transferService.receive(asked.id());
        assertThatThrownBy(() -> transferService.edit(asked.id(), new TransferEdit(null, null, "4010614834", "late note")))
            .isInstanceOf(DamsException.class).hasMessageContaining("can no longer be edited");
    }

    @Test
    void aBranchNotOnTheRequest_cannotEditIt() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));

        userAs(32, Role.STORE_KEEPER, OOB);
        authenticate(32, Role.STORE_KEEPER, Role.STORE_KEEPER, null);
        assertForbidden(() -> transferService.edit(asked.id(), new TransferEdit(null, null, null, "hijack")), "two branches");
    }

    // --- rev 100: transport cost ---

    @Test
    void transportCost_isRecordedOnTheRequest_voidedNeverDeleted_andMovesNoStockOrMoney() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);

        TransferRow withCost = transferService.addCost(asked.id(),
            new TransferCostCreate(java.time.LocalDate.of(2026, 12, 9), new BigDecimal("250.50"), "Bus parcel", "OOJ to OOR"));
        loginKeeper(KEEPER_OOR, OOR);
        transferService.addCost(asked.id(), new TransferCostCreate(java.time.LocalDate.of(2026, 12, 10), new BigDecimal("100"), null, null));
        TransferRow both = transferService.detail(asked.id()).request();

        assertThat(withCost.transportTotal()).isEqualByComparingTo("250.50");
        assertThat(both.transportTotal()).isEqualByComparingTo("350.50");

        Long first = transferService.detail(asked.id()).costs().get(0).id();
        assertThatThrownBy(() -> transferService.voidCost(asked.id(), first, " ")).isInstanceOf(RuntimeException.class);
        TransferRow afterVoid = transferService.voidCost(asked.id(), first, "Wrong amount");
        assertThat(afterVoid.transportTotal()).isEqualByComparingTo("100");
        assertThat(transferService.detail(asked.id()).costs()).hasSize(2);          // the voided line is still there
        assertThat(transferService.detail(asked.id()).costs().get(0).voided()).isTrue();
        assertThatThrownBy(() -> transferService.voidCost(asked.id(), first, "again"))
            .isInstanceOf(DamsException.class).hasMessageContaining("already voided");

        assertThat(fake.ledger).extracting(m -> m.getMovementType()).containsExactly(MovementType.MANUAL_ADD, MovementType.TRANSFER_OUT);
        assertThat(transferService.detail(asked.id()).events()).extracting(e -> e.type())
            .containsExactly("COST_VOIDED", "COST_ADDED", "COST_ADDED");
    }

    @Test
    void transportCost_cannotBeAddedByAnotherBranch_orToADeclinedRequest() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));

        userAs(32, Role.STORE_KEEPER, OOB);
        authenticate(32, Role.STORE_KEEPER, Role.STORE_KEEPER, null);
        assertForbidden(() -> transferService.addCost(asked.id(),
            new TransferCostCreate(java.time.LocalDate.of(2026, 12, 9), BigDecimal.TEN, null, null)), "two branches");

        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.decline(asked.id(), "none left");
        assertThatThrownBy(() -> transferService.addCost(asked.id(),
            new TransferCostCreate(java.time.LocalDate.of(2026, 12, 9), BigDecimal.TEN, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("DECLINED");
    }

    // --- rev 100: use the part from the same request ---

    @Test
    void aReceivedRequest_canBeUsedOnAJobCardFromTheSameRequest_inSteps_andTheLedgerStaysLinked() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 5);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 3, "4010614834", null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);

        loginKeeper(KEEPER_OOR, OOR);
        assertThatThrownBy(() -> transferService.use(asked.id(), new TransferUse(1, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("SENT");   // not here yet
        TransferRow received = transferService.receive(asked.id());
        assertThat(received.canUse()).isTrue();
        assertThat(received.qtyUsed()).isZero();

        TransferRow firstUse = transferService.use(asked.id(), new TransferUse(2, null, "od 02 ab 1234", "fitted"));
        assertThat(firstUse.qtyUsed()).isEqualTo(2);
        assertThat(fake.quantity(OOR, part)).isEqualTo(1);
        var billed = fake.ledger.get(fake.ledger.size() - 1);
        assertThat(billed.getMovementType()).isEqualTo(MovementType.BILLED);
        assertThat(billed.getReference()).isEqualTo("4010614834");        // defaulted from the request
        assertThat(billed.getVehicleNo()).isEqualTo("OD02AB1234");
        assertThat(billed.getTransferId()).isEqualTo(asked.id());

        assertThatThrownBy(() -> transferService.use(asked.id(), new TransferUse(2, "4010699999", null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("Only 1 of the 3");
        TransferRow done = transferService.use(asked.id(), new TransferUse(1, "4010699999", null, null));
        assertThat(done.qtyUsed()).isEqualTo(3);
        assertThat(done.canUse()).isFalse();                              // nothing left to use
        assertThat(transferService.detail(asked.id()).uses()).hasSize(2);
        assertThat(transferService.detail(asked.id()).events()).extracting(e -> e.type()).containsExactly("USED", "USED");
        fake.assertLedgerAddsUp();
    }

    @Test
    void useFromARequest_followsTheBillingRules_claimJobCardsAndOnlyTheRequestingBranch() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 5);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 2, null, null, null, null));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);
        loginKeeper(KEEPER_OOR, OOR);
        transferService.receive(asked.id());

        assertThatThrownBy(() -> transferService.use(asked.id(), new TransferUse(1, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("Job card number is required");
        when(jobCardLookup.countClaimJobCards(ORG, "4010615068")).thenReturn(1L);
        assertThatThrownBy(() -> transferService.use(asked.id(), new TransferUse(1, "4010615068", null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("claim job card");

        loginKeeper(KEEPER_OOJ, OOJ);                                       // the supplier cannot use the requester's part
        assertForbidden(() -> transferService.use(asked.id(), new TransferUse(1, "4010614834", null, null)), "own branch");
        assertThat(fake.quantity(OOR, part)).isEqualTo(2);
        fake.assertLedgerAddsUp();
    }

    // --- rev 100: a part's ID changes over time ---

    @Test
    void changingAPartId_keepsTheOldIdSearchable_andTheStockOnTheSamePart() {
        long part = managerAddsPart("EIC2", "Brake pad front", OOJ, 4);   // the Inventory Manager may change IDs by default

        partIdService.changeCode(part, new PartCodeChange(" eic 3 ", "Eicher re-numbered the part in 2026"));

        StockPage byNew = stockService.search("EIC3", null, false, null);
        StockPage byOld = stockService.search("EIC2", null, false, null);
        assertThat(byNew.rows()).hasSize(1);
        assertThat(byOld.rows()).hasSize(1);                               // an old car arrives with the old ID
        assertThat(byOld.rows().get(0).partId()).isEqualTo(part);
        assertThat(byOld.rows().get(0).partCode()).isEqualTo("EIC3");
        assertThat(byOld.rows().get(0).earlierCodes()).containsExactly("EIC2");
        assertThat(byOld.rows().get(0).totalQuantity()).isEqualTo(4);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(4);
        assertThat(partIdService.history(part)).hasSize(1);
        assertThat(partIdService.history(part).get(0).oldCode()).isEqualTo("EIC2");
        assertThat(partIdService.history(part).get(0).reason()).contains("re-numbered");
        fake.assertLedgerAddsUp();
    }

    @Test
    void anEarlierId_findsTheSamePart_whenAddingStockByHand_soNoDuplicatePartIsCreated() {
        long part = managerAddsPart("EIC2", "Brake pad front", OOJ, 4);
        partIdService.changeCode(part, new PartCodeChange("EIC3", "re-numbered"));

        ActionResult added = stockService.addPart(new AddPartRequest(OOJ, "eic2", "Brake pad front (old label)", null, null, 2, null, null));

        assertThat(added.partId()).isEqualTo(part);
        assertThat(added.quantityAfter()).isEqualTo(6);
        assertThat(fake.parts).hasSize(1);
        assertThat(fake.parts.get(part).getDescription()).isEqualTo("Brake pad front");   // not overwritten by the old label
    }

    @Test
    void aPartId_cannotBecomeAnotherPartsCurrentOrEarlierId() {
        long a = managerAddsPart("EIC2", "Brake pad front", OOJ, 1);
        long b = managerAddsPart("XYZ9", "Oil filter", OOJ, 1);
        partIdService.changeCode(a, new PartCodeChange("EIC3", "re-numbered"));

        assertThatThrownBy(() -> partIdService.changeCode(b, new PartCodeChange("EIC3", "x")))
            .isInstanceOf(DamsException.class).hasMessageContaining("already belongs to another part");
        assertThatThrownBy(() -> partIdService.changeCode(b, new PartCodeChange("EIC2", "x")))
            .isInstanceOf(DamsException.class).hasMessageContaining("already belongs to another part");
        assertThatThrownBy(() -> partIdService.changeCode(b, new PartCodeChange("xyz9", "same")))
            .isInstanceOf(DamsException.class).hasMessageContaining("already has the ID");
        // going back to its own earlier ID is allowed
        assertThat(partIdService.changeCode(a, new PartCodeChange("EIC2", "reverted")).newCode()).isEqualTo("EIC2");
    }

    @Test
    void changingAPartId_isASpecialPermission_theStoreKeeperDoesNotHaveByDefault() {
        long part = managerAddsPart("EIC2", "Brake pad front", OOJ, 1);

        loginKeeper(KEEPER_OOJ, OOJ);
        assertForbidden(() -> partIdService.changeCode(part, new PartCodeChange("EIC3", "x")), "Masters");
        loginOwner();
        assertForbidden(() -> partIdService.changeCode(part, new PartCodeChange("EIC3", "x")), "view-only");
        assertThat(fake.parts.get(part).getPartCode()).isEqualTo("EIC2");
    }

    @Test
    void aRequestOnARenumberedPart_followsThePart_andShowsTheEarlierId() {
        long part = managerAddsPart("EIC2", "Brake pad front", OOJ, 3);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, null, null));

        userAs(MANAGER_ALL, Role.INVENTORY_MANAGER, OOJ, OOB, OOR);
        authenticate(MANAGER_ALL, Role.INVENTORY_MANAGER, Role.INVENTORY_MANAGER, null);
        partIdService.changeCode(part, new PartCodeChange("EIC3", "re-numbered"));

        TransferRow row = transferService.list(null, null).stream().filter(r -> r.id().equals(asked.id())).findFirst().orElseThrow();
        assertThat(row.partCode()).isEqualTo("EIC3");
        assertThat(row.partEarlierCodes()).containsExactly("EIC2");
    }

    // --- fixtures ---

    /** An Inventory Manager (all branches) adds the part with an opening quantity: the usual way stock appears in these tests. */
    private long managerAddsPart(String code, String description, long branchId, int quantity) {
        userAs(MANAGER_ALL, Role.INVENTORY_MANAGER, OOJ, OOB, OOR);
        authenticate(MANAGER_ALL, Role.INVENTORY_MANAGER, Role.INVENTORY_MANAGER, null);
        ActionResult added = stockService.addPart(new AddPartRequest(branchId, code, description, "BOX-1", BigDecimal.valueOf(100), quantity, null, null));
        return added.partId();
    }

    // --- types, quality, floats and bins (rev 106) ---

    @Test
    void newAndUsedUnitsOfOnePart_areSeparateLines_eachWithItsOwnQuantityAndBin() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 2);
        stockService.addPart(new AddPartRequest(OOJ, "IA309072", "Fender Assy RH", "BOX-4", null, 1, PartType.USED, PartQuality.GOOD));

        var row = stockService.search("IA309072", null, false, null).rows().get(0);

        assertThat(row.totalQuantity()).isEqualTo(3);
        assertThat(row.cells()).extracting(c -> c.partType() + " " + c.quality() + " " + c.quantity() + " " + c.bin())
            .containsExactly("NEW NEW 2 BOX-1", "USED GOOD 1 BOX-4");
        assertThat(stockService.search("", null, false, PartType.USED).rows().get(0).totalQuantity()).isEqualTo(1);
        assertThat(stockService.search("", null, false, PartType.FLOAT).rows()).isEmpty();
        fake.assertLedgerAddsUp();
    }

    @Test
    void aUsedPart_needsAQuality_whileNewAndFloatFillTheirOwn() {
        loginManager();

        assertThatThrownBy(() -> stockService.addPart(new AddPartRequest(OOJ, "X1", "Thing", null, null, 1, PartType.USED, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("quality of this used part");
        long added = stockService.addPart(new AddPartRequest(OOJ, "X1", "Thing", null, null, 1, PartType.FLOAT, null)).partId();

        assertThat(fake.quantity(OOJ, added, PartType.FLOAT, PartQuality.EMERGENCY_ONLY)).isEqualTo(1);
    }

    @Test
    void floatStock_cannotBeBilled_toAJobCard() {
        long part = addFloat("IA309072", OOJ, 2);

        assertThatThrownBy(() -> stockService.bill(new BillRequest(OOJ, part, 1, "4010614834", null, null, PartType.FLOAT, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("cannot be sold");
        // a bill that names no type means New, and there is no New stock to take
        assertThatThrownBy(() -> stockService.bill(new BillRequest(OOJ, part, 1, "4010614834", null, null, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("OOJ holds 0");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(2);
    }

    @Test
    void aFloat_leavesStockWhenIssued_andComesBackWhenReturned_inSteps() {
        long part = addFloat("IA309072", OOJ, 3);
        loginKeeper(KEEPER_OOJ, OOJ);

        FloatRow out = floatService.issue(new FloatIssueRequest(OOJ, part, null, 2, "Ramesh (showroom)", "demo vehicle", null));
        assertThat(out.qtyOut()).isEqualTo(2);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(1);
        assertThat(stockService.search("", null, false, null).rows().get(0).floatOut()).isEqualTo(2);

        FloatRow half = floatService.giveBack(out.id(), new FloatReturnRequest(1, "SHOW-1", null));
        assertThat(half.qtyOut()).isEqualTo(1);
        assertThatThrownBy(() -> floatService.giveBack(out.id(), new FloatReturnRequest(2, null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("Only 1");
        FloatRow back = floatService.giveBack(out.id(), new FloatReturnRequest(1, null, null));

        assertThat(back.qtyOut()).isZero();
        assertThat(back.canReturn()).isFalse();
        assertThat(fake.quantity(OOJ, part)).isEqualTo(3);
        assertThat(floatService.list(true)).isEmpty();
        assertThat(floatService.list(false)).hasSize(1);
        assertThat(fake.ledger).extracting(m -> m.getMovementType())
            .containsExactly(MovementType.MANUAL_ADD, MovementType.FLOAT_ISSUE, MovementType.FLOAT_RETURN, MovementType.FLOAT_RETURN);
        assertThat(fake.ledger.get(1).getReference()).isEqualTo(out.floatNo());
        fake.assertLedgerAddsUp();
    }

    @Test
    void onlyFloatStockCanBeIssued_andNotMoreThanIsThere() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 5);      // New stock, no float
        loginKeeper(KEEPER_OOJ, OOJ);

        assertThatThrownBy(() -> floatService.issue(new FloatIssueRequest(OOJ, part, null, 1, "Showroom", null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("holds 0");
        assertThat(fake.quantity(OOJ, part)).isEqualTo(5);
    }

    @Test
    void aFloatThatDoesNotComeBack_isClosedWithAReason_byTheInventoryManagerOnly() {
        long part = addFloat("IA309072", OOJ, 2);
        loginKeeper(KEEPER_OOJ, OOJ);
        FloatRow out = floatService.issue(new FloatIssueRequest(OOJ, part, null, 2, "Showroom", null, null));
        floatService.giveBack(out.id(), new FloatReturnRequest(1, null, null));

        assertForbidden(() -> floatService.closeNotReturned(out.id(), "broken"), "Masters");
        loginManager();
        assertThatThrownBy(() -> floatService.closeNotReturned(out.id(), "  ")).isInstanceOf(DamsException.class);
        FloatRow closed = floatService.closeNotReturned(out.id(), "broken in the showroom");

        assertThat(closed.qtyLost()).isEqualTo(1);
        assertThat(closed.qtyOut()).isZero();
        assertThat(fake.quantity(OOJ, part)).isEqualTo(1);         // no stock moves at close: it left when issued
        fake.assertLedgerAddsUp();
    }

    @Test
    void changingABin_keepsTheOldAndNewNumber_andMovesNoStock() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 2);
        loginKeeper(KEEPER_OOJ, OOJ);

        lineService.changeBin(new BinChangeRequest(OOJ, part, PartType.NEW, PartQuality.NEW, "RACK-9"));

        assertThat(stockService.search("IA309072", null, false, null).rows().get(0).cells().get(0).bin()).isEqualTo("RACK-9");
        assertThat(lineService.binHistory(part)).singleElement().satisfies(c -> {
            assertThat(c.oldBin()).isEqualTo("BOX-1");
            assertThat(c.newBin()).isEqualTo("RACK-9");
        });
        assertThat(fake.ledger).hasSize(1);
        assertForbidden(() -> lineService.changeBin(new BinChangeRequest(OOB, part, PartType.NEW, PartQuality.NEW, "X")), "your own branch");
    }

    @Test
    void changingType_movesUnitsBetweenLines_withTheReason_andNeedsTheCorrectionPermission() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 3);
        loginKeeper(KEEPER_OOJ, OOJ);
        var toUsed = new ReclassifyRequest(OOJ, part, PartType.NEW, PartQuality.NEW, PartType.USED, PartQuality.GOOD, 1, "came off a truck", null);
        assertForbidden(() -> lineService.reclassify(toUsed), "Masters");

        loginManager();
        lineService.reclassify(toUsed);

        assertThat(fake.quantity(OOJ, part, PartType.NEW, PartQuality.NEW)).isEqualTo(2);
        assertThat(fake.quantity(OOJ, part, PartType.USED, PartQuality.GOOD)).isEqualTo(1);
        assertThat(fake.quantity(OOJ, part)).isEqualTo(3);
        assertThat(fake.ledger.get(2).getNote()).isEqualTo("New → Used (Good): came off a truck");
        assertThat(stockService.search("", null, false, PartType.USED).rows().get(0).cells().get(0).bin()).isEqualTo("BOX-1");
        fake.assertLedgerAddsUp();
    }

    @Test
    void aRequest_asksForOneLine_andItArrivesAsTheSameTypeAndQuality() {
        long part = managerAddsPart("IA309072", "Fender Assy RH", OOJ, 2);
        stockService.addPart(new AddPartRequest(OOJ, "IA309072", "Fender Assy RH", null, null, 1, PartType.USED, PartQuality.GOOD));
        loginKeeper(KEEPER_OOR, OOR);

        assertThatThrownBy(() -> transferService.create(new TransferCreate(OOJ, OOR, part, 2, null, null, PartType.USED, PartQuality.GOOD)))
            .isInstanceOf(DamsException.class).hasMessageContaining("OOJ holds 1").hasMessageContaining("Used (Good)");
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, null, null, PartType.USED, PartQuality.GOOD));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow got = transferService.receive(asked.id());

        assertThat(got.partType()).isEqualTo(PartType.USED);
        assertThat(fake.quantity(OOR, part, PartType.USED, PartQuality.GOOD)).isEqualTo(1);
        assertThat(fake.quantity(OOJ, part, PartType.NEW, PartQuality.NEW)).isEqualTo(2);   // New stock untouched
        fake.assertLedgerAddsUp();
    }

    @Test
    void aFloatReceivedFromAnotherBranch_cannotBeUsedOnAJobCard() {
        long part = addFloat("IA309072", OOJ, 1);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow asked = transferService.create(new TransferCreate(OOJ, OOR, part, 1, "4010614834", null, PartType.FLOAT, null));
        loginKeeper(KEEPER_OOJ, OOJ);
        transferService.send(asked.id(), null);
        loginKeeper(KEEPER_OOR, OOR);
        TransferRow got = transferService.receive(asked.id());

        assertThat(got.canUse()).isFalse();
        assertThatThrownBy(() -> transferService.use(asked.id(), new TransferUse(1, "4010614834", null, null)))
            .isInstanceOf(DamsException.class).hasMessageContaining("cannot be sold");
        assertThat(fake.quantity(OOR, part)).isEqualTo(1);
    }

    private long addFloat(String code, long branchId, int quantity) {
        loginManager();
        return stockService.addPart(new AddPartRequest(branchId, code, "Float part", "BOX-1", null, quantity, PartType.FLOAT, null)).partId();
    }

    private void loginManager() {
        userAs(MANAGER_ALL, Role.INVENTORY_MANAGER, OOJ, OOB, OOR);
        authenticate(MANAGER_ALL, Role.INVENTORY_MANAGER, Role.INVENTORY_MANAGER, null);
    }

    private void loginKeeper(long userId, long branchId) {
        userAs(userId, Role.STORE_KEEPER, branchId);
        authenticate(userId, Role.STORE_KEEPER, Role.STORE_KEEPER, null);
    }

    private void loginOwner() {
        userAs(OWNER, Role.OWNER);
        authenticate(OWNER, Role.OWNER, Role.OWNER, null);
    }

    private void loginActing(long userId, Role primary, Role acting, long branchId) {
        userAs(userId, primary);
        authenticate(userId, acting, primary, branchId);
    }

    private void userAs(long userId, Role role, long... branchIds) {
        AppUser u = new AppUser();
        ReflectionTestUtils.setField(u, "id", userId);
        u.setRole(role);
        u.setName("User " + userId);
        u.setActive(true);
        when(userRepo.findByIdAndOrganization_Id(userId, ORG)).thenReturn(Optional.of(u));
        List<UserBranchAccess> rows = new ArrayList<>();
        for (long b : branchIds) {
            UserBranchAccess a = new UserBranchAccess();
            ReflectionTestUtils.setField(a, "branchId", b);
            rows.add(a);
        }
        when(branchAccessRepo.findByUserId(userId)).thenReturn(rows);
    }

    private static void authenticate(long userId, Role acting, Role primary, Long actingBranch) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
            userId, null, List.of(new SimpleGrantedAuthority(acting.name())));
        auth.setDetails(new ActingDetails(primary, actingBranch));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private static Branch branch(long id, String code) {
        Branch b = new Branch();
        ReflectionTestUtils.setField(b, "id", id);
        b.setOrgId(ORG);
        b.setCode(code);
        b.setName(code + " branch");
        b.setActive(true);
        return b;
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String messagePart) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DamsException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(e.getMessage()).contains(messagePart);
        });
    }
}
