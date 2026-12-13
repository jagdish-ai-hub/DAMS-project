package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvTransferCost;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface InvTransferCostRepository extends JpaRepository<InvTransferCost, Long> {

    List<InvTransferCost> findByOrgIdAndTransferIdOrderByIdAsc(Long orgId, Long transferId);

    List<InvTransferCost> findByOrgIdAndTransferIdIn(Long orgId, Collection<Long> transferIds);

    Optional<InvTransferCost> findByIdAndOrgIdAndTransferId(Long id, Long orgId, Long transferId);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
