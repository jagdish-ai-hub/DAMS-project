package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvTransferEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InvTransferEventRepository extends JpaRepository<InvTransferEvent, Long> {

    List<InvTransferEvent> findByOrgIdAndTransferIdOrderByIdDesc(Long orgId, Long transferId);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
