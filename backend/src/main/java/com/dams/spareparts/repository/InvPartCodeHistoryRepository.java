package com.dams.spareparts.repository;

import com.dams.spareparts.entity.InvPartCodeHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface InvPartCodeHistoryRepository extends JpaRepository<InvPartCodeHistory, Long> {

    List<InvPartCodeHistory> findByOrgIdAndPartIdOrderByIdDesc(Long orgId, Long partId);

    List<InvPartCodeHistory> findByOrgIdAndPartIdIn(Long orgId, Collection<Long> partIds);

    List<InvPartCodeHistory> findByOrgIdAndOldCodeIn(Long orgId, Collection<String> oldCodes);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
