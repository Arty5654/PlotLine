package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

class FoodSearchServiceTest {

    private final FoodSearchService service = new FoodSearchService(null);

    /** USDA results in USDA's own order (each with enough nutrients to count) */
    private static JsonNode usda(String... descriptions) {
        ObjectMapper mapper = new ObjectMapper();
        ArrayNode foods = mapper.createArrayNode();
        int id = 1;
        for (String d : descriptions) {
            var food = foods.addObject();
            food.put("fdcId", id++).put("description", d);
            var protein = food.putArray("foodNutrients").addObject();
            protein.put("nutrientNumber", "203").put("unitName", "G").put("value", 20);
        }
        return foods;
    }

    private List<String> names(String query, JsonNode foods) {
        return service.rankGeneric(query, foods).stream().map(f -> (String) f.get("name")).toList();
    }

    @Test
    @DisplayName("A food with every word you typed comes before foods with only some of them")
    void everyWordFirst() {
        // USDA's order for "salmon baked" (shortened); this used to start with Salmon salad and Baked beans
        JsonNode foods = usda("Lomi salmon", "Salmon salad", "Fish, salmon, raw", "Baked beans",
                "Fish, salmon, baked or broiled", "Apple, baked");
        List<String> names = names("salmon baked", foods);
        assertThat(names.get(0)).isEqualTo("Fish, salmon, baked or broiled");
        assertThat(names.indexOf("Fish, salmon, raw")).isLessThan(names.indexOf("Baked beans"));
    }

    @Test
    @DisplayName("Foods USDA files under a group (Fish, salmon, ...) count as that food")
    void groupedFoods() {
        JsonNode foods = usda("Salmon salad", "Salmon cake sandwich", "Lomi salmon", "Fish, salmon, raw");
        assertThat(names("salmon", foods).get(0)).isEqualTo("Fish, salmon, raw");
        // and searching the group itself still finds the group's foods first
        assertThat(names("fish", usda("Fish oil, salmon", "Fish, NFS")).get(0)).isEqualTo("Fish, NFS");
        assertThat(FoodSearchService.head("Fish, salmon, raw")).isEqualTo("salmon");
        assertThat(FoodSearchService.head("Rice, white, cooked")).isEqualTo("Rice");
    }

    @Test
    @DisplayName("The plain food comes before dishes that start with it")
    void plainFoodFirst() {
        assertThat(names("rice", usda("Dirty rice", "Rice dressing", "Rice, white, cooked")).get(0)).isEqualTo("Rice, white, cooked");
        assertThat(service.rankGeneric("rice", usda("Rice, white, cooked")).get(0)).containsKeys("id", "per100g");
    }
}
