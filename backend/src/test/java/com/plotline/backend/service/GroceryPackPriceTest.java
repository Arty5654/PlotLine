package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.plotline.backend.service.GroceryPriceCache.PackPrice;

class GroceryPackPriceTest {

    @Test
    @DisplayName("A quantity costs enough whole packs to hold it")
    void totalIsWholePacks() {
        PackPrice shells = new PackPrice(2.49, 12);
        assertThat(shells.total(12)).isEqualTo(2.49);
        assertThat(shells.total(1)).isEqualTo(2.49);
        assertThat(shells.total(24)).isEqualTo(4.98);
        assertThat(shells.total(25)).isEqualTo(7.47, org.assertj.core.data.Offset.offset(0.001));
        assertThat(shells.total(0)).isEqualTo(2.49); // a missing quantity still means one

        PackPrice tomato = new PackPrice(0.79, 1);
        assertThat(tomato.total(2)).isEqualTo(1.58);
    }

    @Test
    @DisplayName("A nonsense pack count from the AI counts as one, so it can't hide the price")
    void countIsKeptSensible() {
        assertThat(new PackPrice(3.00, 0).count()).isEqualTo(1);
        assertThat(new PackPrice(3.00, -4).count()).isEqualTo(1);
        assertThat(new PackPrice(3.00, 100_000).count()).isEqualTo(500);
        assertThat(new PackPrice(2.499, 1).price()).isEqualTo(2.5);
    }

    @Test
    @DisplayName("The AI's answer is read as JSON, in a code fence or not; a bare number is a price for one")
    void parsesTheAnswer() throws Exception {
        assertThat(OpenAIService.parsePackPrice("{\"price\": 2.49, \"count\": 12}")).isEqualTo(new PackPrice(2.49, 12));
        assertThat(OpenAIService.parsePackPrice("```json\n{\"price\": 3.19, \"count\": 8}\n```")).isEqualTo(new PackPrice(3.19, 8));
        assertThat(OpenAIService.parsePackPrice("{\"price\": 4.99}")).isEqualTo(new PackPrice(4.99, 1));
        assertThat(OpenAIService.parsePackPrice("4.99")).isEqualTo(new PackPrice(4.99, 1));
        assertThatThrownBy(() -> OpenAIService.parsePackPrice("{\"count\": 12}")).isInstanceOf(IllegalArgumentException.class);
    }
}
