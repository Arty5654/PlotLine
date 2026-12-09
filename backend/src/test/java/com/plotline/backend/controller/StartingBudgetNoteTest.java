package com.plotline.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StartingBudgetNoteTest {

    @Test
    @DisplayName("Compare Budgets tells the AI to start from the budget they have, without the 401(k)")
    void startsFromTheirBudget() {
        Map<String, Double> now = new LinkedHashMap<>();
        now.put("Groceries", 350.0);
        now.put("Rent", 1450.0);
        now.put("401(k) Contribution", 500.0);
        String note = BudgetQuizController.startingBudgetNote(now);
        assertThat(note).contains("Groceries: $350", "Rent: $1450", "keep every line exactly as it is").doesNotContain("401");
        assertThat(BudgetQuizController.startingBudgetNote(Map.of())).isEmpty();
    }
}
