package com.dams.invoiceextract.repository;

import com.dams.invoiceextract.entity.ExtractedInvoice;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ExtractedInvoiceRepository extends JpaRepository<ExtractedInvoice, Long> {

    List<ExtractedInvoice> findByOrgIdOrderByIdDesc(Long orgId, Pageable page);

    Optional<ExtractedInvoice> findByIdAndOrgId(Long id, Long orgId);

    List<ExtractedInvoice> findByOrgIdAndDocumentTypeAndDocNoOrderByIdDesc(Long orgId, String documentType, String docNo);

    boolean existsByOrgId(Long orgId);

    /** Super Admin org-purge only. */
    long deleteByOrgId(Long orgId);
}
