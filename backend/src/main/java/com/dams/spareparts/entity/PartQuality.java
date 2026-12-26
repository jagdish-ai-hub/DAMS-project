package com.dams.spareparts.entity;

/** The condition of the stock on a line (rev 106). Mirrors the CHECK constraints on inv_stock.quality. */
public enum PartQuality {
    NEW("New"),
    SAME_AS_NEW("Same as new"),
    GOOD("Good"),
    OTHERS("Others"),
    EMERGENCY_ONLY("Emergency use only");

    private final String label;

    PartQuality(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** The quality written in an Excel cell; null when the cell is blank. */
    public static PartQuality parse(String text) {
        String t = plain(text);
        if (t.isEmpty()) {
            return null;
        }
        for (PartQuality quality : values()) {
            if (t.equals(plain(quality.name())) || t.equals(plain(quality.label))) {
                return quality;
            }
        }
        if (t.equals("OTHER")) {
            return OTHERS;
        }
        if (t.equals("EMERGENCY")) {
            return EMERGENCY_ONLY;
        }
        throw new IllegalArgumentException("Quality '" + text.trim() + "' is not one of New, Same as new, Good, Others, Emergency use only");
    }

    /** "same_as_new", "Same as New " and "SAME-AS-NEW" all become "SAME AS NEW". */
    static String plain(String text) {
        return text == null ? "" : text.toUpperCase().replaceAll("[^A-Z0-9]+", " ").trim();
    }
}
