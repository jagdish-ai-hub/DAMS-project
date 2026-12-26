package com.dams.spareparts.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Float parts lent to the showroom (rev 106). Open while some units are neither returned nor written off. The stock
 * itself moves through the ledger (FLOAT_ISSUE out, FLOAT_RETURN in) with this record's number as the reference.
 */
@Entity
@Table(name = "inv_float_issue")
@Filter(name = "orgFilter", condition = "org_id = :orgId")
@Getter
@Setter
@NoArgsConstructor
public class InvFloatIssue {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "branch_id", nullable = false, updatable = false)
    private Long branchId;

    @Column(name = "part_id", nullable = false, updatable = false)
    private Long partId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private PartQuality quality;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(name = "issued_to", nullable = false, updatable = false, length = 120)
    private String issuedTo;

    @Column(updatable = false, length = 500)
    private String purpose;

    @Column(name = "expected_return", updatable = false)
    private LocalDate expectedReturn;

    @Column(name = "issued_by", updatable = false)
    private Long issuedBy;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt = Instant.now();

    @Column(name = "qty_returned", nullable = false)
    private int qtyReturned;

    /** Units written off as lost or damaged when the record was closed. */
    @Column(name = "qty_lost", nullable = false)
    private int qtyLost;

    @Column(name = "lost_reason", length = 500)
    private String lostReason;

    @Column(name = "closed_by")
    private Long closedBy;

    @Column(name = "closed_at")
    private Instant closedAt;

    /** Units still out with the showroom. */
    public int outstanding() {
        return quantity - qtyReturned - qtyLost;
    }

    public String floatNo() {
        return "FL-" + id;
    }
}
