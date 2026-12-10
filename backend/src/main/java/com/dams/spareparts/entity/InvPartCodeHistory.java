package com.dams.spareparts.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;

import java.time.Instant;

/**
 * One earlier ID of a part (e.g. EIC2 before it became EIC3). Append-only: the row is written when the ID changes and
 * never edited, so any old ID keeps finding the part. Search and Excel uploads resolve these as well as the current code.
 */
@Entity
@Table(name = "inv_part_code_history")
@Filter(name = "orgFilter", condition = "org_id = :orgId")
@Getter
@Setter
@NoArgsConstructor
public class InvPartCodeHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "part_id", nullable = false, updatable = false)
    private Long partId;

    @Column(name = "old_code", nullable = false, updatable = false, length = 40)
    private String oldCode;

    @Column(name = "new_code", nullable = false, updatable = false, length = 40)
    private String newCode;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "changed_by", updatable = false)
    private Long changedBy;

    @Column(name = "changed_at", nullable = false, updatable = false)
    private Instant changedAt = Instant.now();
}
