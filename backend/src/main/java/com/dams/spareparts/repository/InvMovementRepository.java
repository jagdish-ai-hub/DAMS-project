package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvMovement;
import com.dams.spareparts.entity.MovementType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

/** Read access to the ledger plus the deliberate absence of any update or delete: it is append-only. */
public interface InvMovementRepository extends JpaRepository<InvMovement, Long>, JpaSpecificationExecutor<InvMovement> {

    List<InvMovement> findByOrgIdOrderByIdDesc(Long orgId, Pageable page);

    boolean existsByOrgId(Long orgId);

    /** What the ledger says a branch holds of a part (all types): must equal the sum of its inv_stock lines. */
    @Query("select coalesce(sum(m.qtyChange), 0) from InvMovement m where m.branchId = :branchId and m.partId = :partId")
    long sumChange(@Param("branchId") Long branchId, @Param("partId") Long partId);

    /** Per branch since a moment: number of bills and units billed. */
    @Query("""
        select m.branchId, count(m), coalesce(sum(-m.qtyChange), 0)
        from InvMovement m
        where m.orgId = :orgId and m.movementType = com.dams.spareparts.entity.MovementType.BILLED
          and m.createdAt >= :since
        group by m.branchId
        """)
    List<Object[]> billedSince(@Param("orgId") Long orgId, @Param("since") Instant since);

    /** Units billed to job cards from each request (BILLED rows carrying the request id): transferId, units. */
    @Query("""
        select m.transferId, coalesce(sum(-m.qtyChange), 0)
        from InvMovement m
        where m.orgId = :orgId and m.transferId in :ids
          and m.movementType = com.dams.spareparts.entity.MovementType.BILLED
        group by m.transferId
        """)
    List<Object[]> usedByTransfer(@Param("orgId") Long orgId, @Param("ids") java.util.Collection<Long> ids);

    /** The job-card bills made from one request, oldest first. */
    List<InvMovement> findByOrgIdAndTransferIdAndMovementTypeOrderByIdAsc(Long orgId, Long transferId, MovementType type);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
