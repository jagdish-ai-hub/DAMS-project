package com.dams.invoiceextract.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * An Eicher dealer invoice / claim that the Finance Manager read from a PDF and saved (rev 102). Append-only: the
 * columns are never updated, and a corrected copy is saved as a new record. Only the figures are kept, not the PDF.
 */
@Entity
@Table(name = "extracted_invoice")
@Filter(name = "orgFilter", condition = "org_id = :orgId")
@Getter
@Setter
@NoArgsConstructor
public class ExtractedInvoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "document_type", nullable = false, updatable = false, length = 20)
    private String documentType;

    @Column(name = "document_label", nullable = false, updatable = false, length = 80)
    private String documentLabel;

    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;

    @Column(name = "doc_no", updatable = false, length = 60)
    private String docNo;

    @Column(name = "job_card_no", updatable = false, length = 60)
    private String jobCardNo;

    @Column(name = "vehicle_no", updatable = false, length = 40)
    private String vehicleNo;

    @Column(name = "grand_total", updatable = false, precision = 14, scale = 2)
    private BigDecimal grandTotal;

    @Column(name = "checks_passed", nullable = false, updatable = false)
    private int checksPassed;

    @Column(name = "checks_total", nullable = false, updatable = false)
    private int checksTotal;

    @Column(nullable = false, updatable = false)
    private boolean edited;

    @Column(name = "read_json", nullable = false, updatable = false, columnDefinition = "text")
    private String readJson;

    @Column(name = "saved_json", nullable = false, updatable = false, columnDefinition = "text")
    private String savedJson;

    @Column(name = "saved_by", updatable = false)
    private Long savedBy;

    @Column(name = "saved_at", nullable = false, updatable = false)
    private Instant savedAt = Instant.now();
}
