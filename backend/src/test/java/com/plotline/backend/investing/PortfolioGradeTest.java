package com.plotline.backend.investing;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PortfolioGradeTest {

    @Test
    @DisplayName("The same score always gets the same letter")
    void letters() {
        assertThat(PortfolioGrade.letter(10)).isEqualTo("A+");
        assertThat(PortfolioGrade.letter(9.5)).isEqualTo("A+");
        assertThat(PortfolioGrade.letter(9.2)).isEqualTo("A");
        assertThat(PortfolioGrade.letter(8.0)).isEqualTo("B+");
        assertThat(PortfolioGrade.letter(7.0)).isEqualTo("B-");
        assertThat(PortfolioGrade.letter(6.96)).isEqualTo("B-"); // shown as 7.0
        assertThat(PortfolioGrade.letter(6.9)).isEqualTo("C+");
        assertThat(PortfolioGrade.letter(4.0)).isEqualTo("D-");
        assertThat(PortfolioGrade.letter(3.9)).isEqualTo("F");
        assertThat(PortfolioGrade.letter(1)).isEqualTo("F");
    }
}
