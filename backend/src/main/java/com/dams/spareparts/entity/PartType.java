package com.dams.spareparts.entity;

/**
 * What kind of stock a line is (rev 106). Mirrors the CHECK constraints on inv_stock.part_type.
 *
 * FLOAT stock is lent to the showroom: it can be issued and must come back, and it can never be billed to a job card.
 */
public enum PartType {
    NEW("New", PartQuality.NEW),
    /** A used part has no default quality: the person must say what condition it is in. */
    USED("Used", null),
    FLOAT("Float", PartQuality.EMERGENCY_ONLY),
    OTHER("Other", PartQuality.OTHERS);

    private final String label;
    private final PartQuality defaultQuality;

    PartType(String label, PartQuality defaultQuality) {
        this.label = label;
        this.defaultQuality = defaultQuality;
    }

    public String label() {
        return label;
    }

    /** Filled in when none is given; null means it has to be chosen. */
    public PartQuality defaultQuality() {
        return defaultQuality;
    }

    /** Whether stock of this type may be billed (sold) on a job card. */
    public boolean sellable() {
        return this != FLOAT;
    }

    /** The type written in an Excel cell ("Used", "float", "Others"); null when the cell is blank. */
    public static PartType parse(String text) {
        String t = PartQuality.plain(text);
        if (t.isEmpty()) {
            return null;
        }
        for (PartType type : values()) {
            if (t.equals(PartQuality.plain(type.name())) || t.equals(PartQuality.plain(type.label))) {
                return type;
            }
        }
        if (t.equals("OTHERS")) {
            return OTHER;
        }
        throw new IllegalArgumentException("Type '" + text.trim() + "' is not one of New, Used, Float, Other");
    }
}
