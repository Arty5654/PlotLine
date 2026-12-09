package com.plotline.backend.plan;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Saving and investing lines are never spending: the Costs tab, Feedback and the weekly recap agree. */
class BudgetLinesSavingTest {

    @Test
    @DisplayName("Savings, investing, goal lines and the extra debt payment are saving; everyday lines aren't")
    void isSaving() {
        assertThat(BudgetLines.isSaving("Emergency Fund")).isTrue();
        assertThat(BudgetLines.isSaving(" roth ira ")).isTrue();
        assertThat(BudgetLines.isSaving("Brokerage")).isTrue();
        assertThat(BudgetLines.isSaving("Savings - Japan trip")).isTrue();
        assertThat(BudgetLines.isSaving("Extra Debt Payment")).isTrue();
        assertThat(BudgetLines.isSaving("Groceries")).isFalse();
        assertThat(BudgetLines.isSaving("Debt - Chase Card")).isFalse();   // a minimum is a bill
        assertThat(BudgetLines.isSaving("Savings Account Fees")).isFalse();
    }
}
