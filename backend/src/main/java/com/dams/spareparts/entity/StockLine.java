package com.dams.spareparts.entity;

import com.dams.common.exception.DamsException;

/**
 * Type and quality together: what makes one stock line of a part at a branch different from another. A branch can hold
 * two New in BOX-1 and one Used (Good) in BOX-4 of the same part.
 */
public record StockLine(PartType type, PartQuality quality) {

    /** New stock in New condition: everything that existed before rev 106. */
    public static final StockLine PLAIN = new StockLine(PartType.NEW, PartQuality.NEW);

    /** Fills in the defaults: no type means New; no quality means the type's own, which Used does not have. */
    public static StockLine of(PartType type, PartQuality quality) {
        PartType t = type == null ? PartType.NEW : type;
        PartQuality q = quality == null ? t.defaultQuality() : quality;
        if (q == null) {
            throw DamsException.badRequest("Choose the quality of this used part");
        }
        return new StockLine(t, q);
    }

    /** "New", "Used (Good)", "Float (Emergency use only)". */
    public String label() {
        return equals(PLAIN) ? type.label() : type.label() + " (" + quality.label() + ")";
    }

    /** " as Used (Good)" for messages; nothing for plain New stock. */
    public String suffix() {
        return equals(PLAIN) ? "" : " as " + label();
    }
}
