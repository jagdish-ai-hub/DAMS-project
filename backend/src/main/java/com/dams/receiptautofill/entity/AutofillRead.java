package com.dams.receiptautofill.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;

import java.time.Instant;

/** One PDF read by a cashier during the auto-fill trial (rev 107). Holds no customer details. */
@Entity
@Table(name = "receipt_autofill_read")
@Filter(name = "orgFilter", condition = "org_id = :orgId")
@Getter
@Setter
@NoArgsConstructor
public class AutofillRead {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "branch_id", nullable = false, updatable = false)
    private Long branchId;

    @Column(name = "user_id", updatable = false)
    private Long userId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;

    @Column(name = "document_type", updatable = false, length = 20)
    private String documentType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private AutofillStatus status;

    @Column(name = "checks_passed", nullable = false, updatable = false)
    private int checksPassed;

    @Column(name = "checks_total", nullable = false, updatable = false)
    private int checksTotal;

    @Column(name = "error_message", updatable = false, length = 500)
    private String errorMessage;

    @Column(name = "changed_fields", length = 300)
    private String changedFields;
}
