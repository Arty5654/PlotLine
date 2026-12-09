package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class GroceryQuantityTest {

    @Test
    @DisplayName("A recipe amount used as the quantity (\"15\", \"15 oz container\") is one package")
    void amountIsOnePackage() {
        assertThat(GroceryQuantity.toBuy(15, "15 oz container")).isEqualTo(1);   // the Lasagna ricotta
        assertThat(GroceryQuantity.toBuy(2, "2 cups shredded")).isEqualTo(1);    // the Lasagna mozzarella
        assertThat(GroceryQuantity.toBuy(16, "16-ounce box")).isEqualTo(1);
        assertThat(GroceryQuantity.toBuy(3, "3 cloves, minced")).isEqualTo(1);
        assertThat(GroceryQuantity.toBuy(2, "about 1.5 cups")).isEqualTo(1);     // rounded up
        assertThat(GroceryQuantity.toBuy(500, "500 g")).isEqualTo(1);
        assertThat(GroceryQuantity.toBuy(2, "2 Tbsp")).isEqualTo(1);
    }

    @Test
    @DisplayName("Real counts are kept: pieces, packages, pounds, and amounts that don't match the quantity")
    void countsAreKept() {
        assertThat(GroceryQuantity.toBuy(6, "large")).isEqualTo(6);
        assertThat(GroceryQuantity.toBuy(12, "Regular or whole wheat")).isEqualTo(12);
        assertThat(GroceryQuantity.toBuy(2, "2 pounds")).isEqualTo(2);           // two packs of chicken
        assertThat(GroceryQuantity.toBuy(2, "15 oz container")).isEqualTo(2);    // two tubs
        assertThat(GroceryQuantity.toBuy(2, "2 garlic bulbs")).isEqualTo(2);     // "g" only as a unit
        assertThat(GroceryQuantity.toBuy(1, "15 oz")).isEqualTo(1);
        assertThat(GroceryQuantity.toBuy(0, null)).isEqualTo(1);
        assertThat(GroceryQuantity.toBuy(4, "")).isEqualTo(4);
    }

    @Test
    @DisplayName("An AI items array is fixed in place")
    void normalizesItems() throws Exception {
        JsonNode items = new ObjectMapper().readTree("""
            [{"name": "Ricotta cheese", "quantity": 15, "notes": "15 oz container"},
             {"name": "Eggs", "quantity": 6},
             {"name": "Salt"}]
            """);
        GroceryQuantity.normalize(items);
        assertThat(items.get(0).get("quantity").asInt()).isEqualTo(1);
        assertThat(items.get(1).get("quantity").asInt()).isEqualTo(6);
        assertThat(items.get(1).get("notes").asText()).isEqualTo("1 carton (12), need 6");
        assertThat(items.get(2).has("quantity")).isFalse();
    }

    @Test
    @DisplayName("Items sold in packs say which pack they're priced as (demo 4: \"1 egg\" was priced as a carton)")
    void packNotes() {
        assertThat(GroceryQuantity.packNote("Eggs", 1, "1 egg")).isEqualTo("1 carton (12), need 1");
        assertThat(GroceryQuantity.packNote("Large eggs", 6, "6 large eggs")).isEqualTo("1 carton (12), need 6");
        assertThat(GroceryQuantity.packNote("Eggs", 12, "")).isEqualTo("1 carton (12)");
        assertThat(GroceryQuantity.packNote("Eggs", 18, null)).isEqualTo("2 cartons (12 each), need 18");
        assertThat(GroceryQuantity.packNote("Eggs", 2, "large, beaten")).isEqualTo("large, beaten; 1 carton (12), need 2");
        assertThat(GroceryQuantity.packNote("Eggs", 1, "1 carton (12)")).isEqualTo("1 carton (12)");   // already says it
        assertThat(GroceryQuantity.packNote("Taco shells", 12, "hard")).isEqualTo("hard; 1 box (12)");
        assertThat(GroceryQuantity.packNote("Hamburger buns", 4, "4 buns")).isEqualTo("1 bag (8), need 4");
        assertThat(GroceryQuantity.packNote("Flour tortillas", 8, "")).isEqualTo("1 pack (10), need 8");
        // not packed by the piece: left alone
        assertThat(GroceryQuantity.packNote("Egg noodles", 1, "12 oz bag")).isEqualTo("12 oz bag");
        assertThat(GroceryQuantity.packNote("Eggplant", 1, "1 medium")).isEqualTo("1 medium");
        assertThat(GroceryQuantity.packNote("Ricotta cheese", 1, "15 oz container")).isEqualTo("15 oz container");
    }
}
