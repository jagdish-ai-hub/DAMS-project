package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvFloatIssue;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface InvFloatIssueRepository extends JpaRepository<InvFloatIssue, Long> {

    /** Locked so two clicks on Return cannot both put the same unit back. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from InvFloatIssue f where f.id = :id and f.orgId = :orgId")
    Optional<InvFloatIssue> findLocked(@Param("id") Long id, @Param("orgId") Long orgId);

    List<InvFloatIssue> findByOrgIdOrderByIdDesc(Long orgId, Pageable page);

    /** Everything still out with the showroom, newest first. */
    @Query("select f from InvFloatIssue f where f.orgId = :orgId and f.quantity > f.qtyReturned + f.qtyLost order by f.id desc")
    List<InvFloatIssue> findOpen(@Param("orgId") Long orgId);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
