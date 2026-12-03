package com.plotline.backend.investing;

/**
 * The portfolio rating's letter grade, worked out from its 1-10 score (not by the AI, so the same score always
 * gets the same letter). Each half point is one step: 9.5+ is A+, 9 A, 8.5 A-, 8 B+, 7.5 B, 7 B-, and so on.
 */
public final class PortfolioGrade {
    private PortfolioGrade() { }

    private static final String[] LETTERS = { "A+", "A", "A-", "B+", "B", "B-", "C+", "C", "C-", "D+", "D", "D-" };

    public static String letter(double score) {
        double shown = Math.round(score * 10) / 10.0; // the app shows one decimal; grade what it shows
        for (int i = 0; i < LETTERS.length; i++) {
            if (shown >= 9.5 - i * 0.5) return LETTERS[i];
        }
        return "F";
    }
}
