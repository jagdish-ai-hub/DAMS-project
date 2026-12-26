package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvBinChange;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InvBinChangeRepository extends JpaRepository<InvBinChange, Long> {

    List<InvBinChange> findByOrgIdAndPartIdOrderByIdDesc(Long orgId, Long partId);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
