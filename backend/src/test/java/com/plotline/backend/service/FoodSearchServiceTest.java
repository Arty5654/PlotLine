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

    // ── portions ─────────────────────────────────────────────────────────────

    private static JsonNode measures(String json) throws Exception {
        return new ObjectMapper().readTree(json);
    }

    private static List<String> labels(JsonNode measures) {
        return FoodSearchService.genericPortions(measures).stream().map(p -> (String) p.get("label")).toList();
    }

    @Test
    @DisplayName("The portion people usually eat comes first: a medium apple, not USDA's \"1 small\"")
    void usualPortionFirst() throws Exception {
        // "Apple, raw" as USDA sends it (array order isn't rank order)
        JsonNode apple = measures("""
                [{"rank":1,"disseminationText":"1 small","gramWeight":165},
                 {"rank":7,"disseminationText":"1 single serving package","gramWeight":34},
                 {"rank":8,"disseminationText":"Quantity not specified","gramWeight":200},
                 {"rank":5,"disseminationText":"1 slice","gramWeight":25},
                 {"rank":2,"disseminationText":"1 medium","gramWeight":200},
                 {"rank":4,"disseminationText":"1 extra large","gramWeight":295},
                 {"rank":3,"disseminationText":"1 large","gramWeight":242},
                 {"rank":6,"disseminationText":"1 cup","gramWeight":125}]""");
        assertThat(labels(apple)).containsExactly("1 medium", "1 small", "1 large", "1 extra large", "1 slice",
                "1 cup", "1 single serving package");

        JsonNode chicken = measures("""
                [{"rank":6,"disseminationText":"1 oz, cooked","gramWeight":28.35},
                 {"rank":8,"disseminationText":"Quantity not specified","gramWeight":120},
                 {"rank":2,"disseminationText":"1 breast","gramWeight":120},
                 {"rank":1,"disseminationText":"1 cup, cooked, diced","gramWeight":135}]""");
        assertThat(labels(chicken).get(0)).isEqualTo("1 breast");
    }

    @Test
    @DisplayName("With no portion near the usual amount, USDA's order stands; helper rows are dropped")
    void noUsualPortionKeepsUsdaOrder() throws Exception {
        JsonNode coconutMilk = measures("""
                [{"rank":3,"disseminationText":"Guideline amount per fl oz of beverage","gramWeight":2.5},
                 {"rank":2,"disseminationText":"1 fl oz","gramWeight":30.5},
                 {"rank":1,"disseminationText":"1 cup","gramWeight":244},
                 {"rank":5,"disseminationText":"Quantity not specified","gramWeight":160}]""");
        assertThat(labels(coconutMilk)).containsExactly("1 cup", "1 fl oz");
        assertThat(labels(measures("[]"))).isEmpty();
    }

    @Test
    @DisplayName("A food USDA sends without portions takes the same food's (demo 4: Bananas, raw had only g / oz / lb)")
    void borrowedPortions() throws Exception {
        // as USDA's search sent "banana" on 2026-12-07: portions only on the survey foods
        JsonNode foods = new ObjectMapper().readTree("""
            [{"fdcId": 1, "description": "Bananas, raw", "foodNutrients": [{"nutrientNumber": "208", "unitName": "KCAL", "value": 89}, {"nutrientNumber": "205", "unitName": "G", "value": 23}]},
             {"fdcId": 2, "description": "Banana, raw", "foodNutrients": [{"nutrientNumber": "208", "unitName": "KCAL", "value": 89}, {"nutrientNumber": "205", "unitName": "G", "value": 23}],
              "foodMeasures": [{"disseminationText": "Quantity not specified", "gramWeight": 118},
                               {"disseminationText": "1 cup, mashed", "gramWeight": 225, "rank": 1},
                               {"disseminationText": "1 banana", "gramWeight": 118, "rank": 2}]},
             {"fdcId": 3, "description": "Banana, baked", "foodNutrients": [{"nutrientNumber": "208", "unitName": "KCAL", "value": 110}, {"nutrientNumber": "205", "unitName": "G", "value": 23}],
              "foodMeasures": [{"disseminationText": "1 cup", "gramWeight": 150, "rank": 1}]},
             {"fdcId": 4, "description": "Bananas, overripe, raw", "foodNutrients": [{"nutrientNumber": "208", "unitName": "KCAL", "value": 85}, {"nutrientNumber": "205", "unitName": "G", "value": 23}]},
             {"fdcId": 5, "description": "Bananas, dehydrated, or banana powder", "foodNutrients": [{"nutrientNumber": "208", "unitName": "KCAL", "value": 346}, {"nutrientNumber": "205", "unitName": "G", "value": 23}]}]
            """);
        var byName = new java.util.HashMap<String, List<String>>();
        for (var food : service.rankGeneric("banana", foods)) {
            @SuppressWarnings("unchecked")
            var portions = (List<java.util.Map<String, Object>>) food.get("portions");
            byName.put((String) food.get("name"), portions.stream().map(p -> (String) p.get("label")).toList());
        }
        assertThat(byName.get("Bananas, raw")).containsExactly("1 banana", "1 cup, mashed");
        assertThat(byName.get("Bananas, overripe, raw")).containsExactly("1 banana", "1 cup, mashed");
        assertThat(byName.get("Banana, baked")).containsExactly("1 cup");              // its own
        assertThat(byName.get("Bananas, dehydrated, or banana powder")).isEmpty();     // no raw or baked one fits
    }

    // ── demo 2026-12-08 ──────────────────────────────────────────────────────

    private static String food(int id, String description, double kcal, String measuresJson) {
        return "{\"fdcId\": " + id + ", \"description\": \"" + description + "\", \"foodNutrients\": [{\"nutrientNumber\": \"208\", "
                + "\"unitName\": \"KCAL\", \"value\": " + kcal + "}, {\"nutrientNumber\": \"203\", \"unitName\": \"G\", \"value\": 10}]"
                + (measuresJson == null ? "" : ", \"foodMeasures\": " + measuresJson) + "}";
    }

    @SuppressWarnings("unchecked")
    private static List<String> portionsOf(List<java.util.Map<String, Object>> foods, String name) {
        return foods.stream().filter(f -> f.get("name").equals(name)).findFirst().map(f ->
                ((List<java.util.Map<String, Object>>) f.get("portions")).stream().map(p -> (String) p.get("label")).toList()).orElseThrow();
    }

    @Test
    @DisplayName("\"egg large\": the Foundation large egg gets \"1 egg\" from Egg, whole, raw (it leaves \"raw\" unsaid)")
    void largeEggBorrowsOneEgg() throws Exception {
        String egg = "[{\"disseminationText\": \"1 egg\", \"gramWeight\": 50, \"rank\": 1}, {\"disseminationText\": \"1 cup\", \"gramWeight\": 245, \"rank\": 2}]";
        JsonNode foods = new ObjectMapper().readTree("[" + String.join(",",
                food(1, "Eggs, Grade A, Large, egg white", 55, null),
                food(2, "Eggs, Grade A, Large, egg whole", 148, null),
                food(3, "Egg, Benedict", 288, "[{\"disseminationText\": \"1 egg\", \"gramWeight\": 155, \"rank\": 1}]"),
                food(4, "Egg, whole, pickled", 154, "[{\"disseminationText\": \"1 egg\", \"gramWeight\": 50, \"rank\": 1}]"),
                food(5, "Egg, whole, raw", 143, egg),
                food(6, "Eggs, whole, dried", 592, null)) + "]");
        var ranked = service.rankGeneric("egg large", foods);
        assertThat(portionsOf(ranked, "Eggs, Grade A, Large, egg whole")).containsExactly("1 egg", "1 cup");
        assertThat(portionsOf(ranked, "Eggs, Grade A, Large, egg white")).isEmpty();      // a white isn't a whole egg
        assertThat(portionsOf(ranked, "Eggs, whole, dried")).isEmpty();                   // dried isn't "as it comes"
    }

    @Test
    @DisplayName("\"chicken breast cooked\": plain cooked breast before breaded tenders; \"rice cooked\": rice before rice noodles")
    void madeOtherwiseRanksLower() {
        List<String> chicken = names("chicken breast cooked", usda("Chicken breast tenders, breaded, cooked, microwaved",
                "Chicken breast, NS as to cooking method, skin not eaten",
                "Chicken, broilers or fryers, breast, meat only, cooked, fried",
                "Chicken, broilers or fryers, breast, meat only, cooked, roasted"));
        assertThat(chicken.get(0)).isEqualTo("Chicken, broilers or fryers, breast, meat only, cooked, roasted");
        assertThat(chicken.indexOf("Chicken breast tenders, breaded, cooked, microwaved"))
                .isGreaterThan(chicken.indexOf("Chicken, broilers or fryers, breast, meat only, cooked, fried"));
        // what you typed isn't held against it
        assertThat(names("chicken breast breaded", usda("Chicken breast, roasted", "Chicken breast tenders, breaded, cooked")).get(0))
                .isEqualTo("Chicken breast tenders, breaded, cooked");

        List<String> rice = names("rice cooked", usda("Rice noodles, cooked", "Rice, cooked, NFS", "Rice, white, cooked, no added fat"));
        assertThat(rice.get(0)).isEqualTo("Rice, cooked, NFS");
        assertThat(rice.indexOf("Rice noodles, cooked")).isEqualTo(2);
    }

    @Test
    @DisplayName("A bare size portion names the food: \"1 small tortilla\", not \"1 small\"")
    void sizeNamesTheFood() {
        assertThat(FoodSearchService.withNoun("1 small", "Tortilla, flour")).isEqualTo("1 small tortilla");
        assertThat(FoodSearchService.withNoun("1 medium", "Bananas, raw")).isEqualTo("1 medium banana");
        assertThat(FoodSearchService.withNoun("1 large", "Tomatoes, red, ripe, raw")).isEqualTo("1 large tomato");
        assertThat(FoodSearchService.withNoun("1 extra large", "Fish, salmon, raw")).isEqualTo("1 extra large salmon");
        assertThat(FoodSearchService.withNoun("1 cup, mashed", "Bananas, raw")).isEqualTo("1 cup, mashed");   // says enough
        assertThat(FoodSearchService.withNoun("1 small", "Chicken breast, roasted")).isEqualTo("1 small chicken breast");
    }
}
