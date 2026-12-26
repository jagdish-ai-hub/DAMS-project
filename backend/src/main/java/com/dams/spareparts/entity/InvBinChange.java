package com.dams.spareparts.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;

import java.time.Instant;

/** One change of a stock line's bin number (rev 106). Append-only. */
@Entity
@Table(name = "inv_bin_change")
@Filter(name = "orgFilter", condition = "org_id = :orgId")
@Getter
@Setter
@NoArgsConstructor
public class InvBinChange {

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
    @Column(name = "part_type", nullable = false, updatable = false, length = 10)
    private PartType partType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private PartQuality quality;

    @Column(name = "old_bin", updatable = false, length = 60)
    private String oldBin;

    @Column(name = "new_bin", updatable = false, length = 60)
    private String newBin;

    @Column(name = "changed_by", updatable = false)
    private Long changedBy;

    @Column(name = "acting_role", updatable = false, length = 50)
    private String actingRole;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt = Instant.now();
}
