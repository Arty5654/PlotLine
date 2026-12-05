package com.plotline.backend.costs;

/**
 * Spending is kept per week and per month; the type becomes part of the S3 file name
 * (users/<u>/costs/<type>/...), so nothing else is accepted.
 */
public final class CostType {

    private CostType() {}

    public static final String INVALID = "Type must be weekly or monthly.";

    /** "weekly" or "monthly" (any case), or null for anything else */
    public static String parse(String raw) {
        if ("weekly".equalsIgnoreCase(raw)) return "weekly";
        if ("monthly".equalsIgnoreCase(raw)) return "monthly";
        return null;
    }

    /** "weekly" or "monthly", or IllegalArgumentException */
    public static String require(Object raw) {
        String type = parse(raw == null ? null : raw.toString());
        if (type == null) throw new IllegalArgumentException(INVALID);
        return type;
    }
}
