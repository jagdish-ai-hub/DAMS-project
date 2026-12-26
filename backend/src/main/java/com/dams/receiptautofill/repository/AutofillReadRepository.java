package com.dams.receiptautofill.repository;

import com.dams.receiptautofill.entity.AutofillRead;
import com.dams.receiptautofill.entity.AutofillStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AutofillReadRepository extends JpaRepository<AutofillRead, Long> {

    Optional<AutofillRead> findByIdAndOrgId(Long id, Long orgId);

    long countByOrgId(Long orgId);

    long countByOrgIdAndStatus(Long orgId, AutofillStatus status);

    long countByOrgIdAndStatusAndChangedFieldsIsNotNull(Long orgId, AutofillStatus status);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
