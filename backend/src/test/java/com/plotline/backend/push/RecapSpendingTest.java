package com.plotline.backend.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecapSpendingTest {

    @Test
    @DisplayName("The weekly recap leaves savings goal lines out of what was spent")
    void recapLeavesOutGoals() {
        Map<String, Object> week = new LinkedHashMap<>();
        week.put("Groceries", 120);
        week.put("Savings - Japan trip", 60);
        week.put("Emergency Fund", 150);
        assertThat(WeeklyRecapService.spendingTotal(week)).isEqualTo(120.0);
    }
}
