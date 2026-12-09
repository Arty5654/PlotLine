package com.plotline.backend.features;

import com.fasterxml.jackson.databind.JsonNode;
import com.plotline.backend.dto.DietaryRestrictions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Grocery page: lists made by AI from a meal (with their recipe) or from a goal. */
class GroceryFeatureTest extends FeatureTestBase {

    private static final String WITH_RECIPE = """
        {"items": [{"name": "Spaghetti", "quantity": 1}, {"name": "Ground Beef", "quantity": 1, "notes": "1 lb"}],
         "meal": {"mealName": "Spaghetti Bolognese", "ingredients": ["1 lb spaghetti", "1 lb ground beef"],
                  "recipe": ["Step 1: Brown the beef.", "Step 2: Simmer with sauce.", "Step 3: Serve over pasta."],
                  "optionalToppings": ["Parmesan"]}}
        """;

    private JsonNode details(User me, String listId) throws Exception {
        return ok(getAs(me, "/api/groceryLists/{id}/details", listId).param("username", me.name()));
    }

    @Test
    @DisplayName("From a meal: one AI answer makes the grocery list and its recipe, linked together")
    void fromMealMakesListAndRecipe() throws Exception {
        when(openAIService.generateGroceryListFromMeal(anyString(), any(DietaryRestrictions.class))).thenReturn(WITH_RECIPE);
        User me = newUser();

        String listId = ok(postJson(me, "/api/groceryLists/generate-from-meal",
                Map.of("mealName", "Spaghetti Bolognese", "username", me.name()))).asText();

        JsonNode list = details(me, listId);
        assertThat(list.get("source").asText()).isEqualTo("meal");
        assertThat(list.get("items")).hasSize(2);
        String mealId = list.get("mealID").asText();
        assertThat(mealId).isNotBlank();

        JsonNode meal = ok(getAs(me, "/api/meals/{u}/meals/{m}", me.name(), mealId));
        assertThat(meal.get("mealName").asText()).isEqualTo("Spaghetti Bolognese");
        assertThat(meal.get("recipe")).hasSize(3);
        assertThat(meal.get("listID").asText()).isEqualTo(listId);
    }

    @Test
    @DisplayName("From a meal: a recipe amount the AI put in quantity (\"15\", \"15 oz container\") becomes one package")
    void fromMealAmountsBecomePackages() throws Exception {
        when(openAIService.generateGroceryListFromMeal(anyString(), any(DietaryRestrictions.class))).thenReturn("""
            {"items": [{"name": "Ricotta Cheese", "quantity": 15, "notes": "15 oz container"},
                       {"name": "Mozzarella Cheese", "quantity": 2, "notes": "2 cups shredded"},
                       {"name": "Eggs", "quantity": 6, "notes": "large"},
                       {"name": "Chicken Breast", "quantity": 2, "notes": "2 pounds"}],
             "meal": {"mealName": "Lasagna", "ingredients": ["15 oz ricotta"], "recipe": ["Step 1: Layer and bake."]}}
            """);
        User me = newUser();

        String listId = ok(postJson(me, "/api/groceryLists/generate-from-meal",
                Map.of("mealName", "Lasagna", "username", me.name()))).asText();

        Map<String, Integer> quantities = new java.util.HashMap<>();
        details(me, listId).get("items").forEach(i -> quantities.put(i.get("name").asText(), i.get("quantity").asInt()));
        assertThat(quantities).containsEntry("Ricotta Cheese", 1).containsEntry("Mozzarella Cheese", 1)
                .containsEntry("Eggs", 6).containsEntry("Chicken Breast", 2);
    }

    @Test
    @DisplayName("From a meal: an answer without a recipe (the old format) still makes the list, with no recipe yet")
    void fromMealOldFormat() throws Exception {
        when(openAIService.generateGroceryListFromMeal(anyString(), any(DietaryRestrictions.class)))
                .thenReturn("[{\"name\": \"Eggs\", \"quantity\": 6}]");
        User me = newUser();

        String listId = ok(postJson(me, "/api/groceryLists/generate-from-meal",
                Map.of("mealName", "Omelette", "username", me.name()))).asText();

        JsonNode list = details(me, listId);
        assertThat(list.get("items")).hasSize(1);
        assertThat(list.get("source").asText()).isEqualTo("meal");
        assertThat(list.path("mealID").isMissingNode() || list.get("mealID").isNull()).isTrue();
    }

    @Test
    @DisplayName("From a meal with dietary changes: the reply says so, the list is named after the recipe (no \"(Modified...)\"), and it still gets its recipe")
    void fromMealModified() throws Exception {
        when(openAIService.generateGroceryListFromMeal(anyString(), any(DietaryRestrictions.class))).thenReturn(
                WITH_RECIPE.replaceFirst("\\{", "{\"modifications\": \"Used turkey instead of beef\", "));
        User me = newUser();

        String body = ok(postJson(me, "/api/groceryLists/generate-from-meal",
                Map.of("mealName", "Spaghetti Bolognese", "username", me.name()))).asText();
        assertThat(body).startsWith("MODIFIED:").contains("Used turkey instead of beef");
        String listId = objectMapper.readTree(body.substring("MODIFIED:".length())).get("listId").asText();

        JsonNode list = details(me, listId);
        assertThat(list.get("name").asText()).isEqualTo("Spaghetti Bolognese").doesNotContain("Modified");
        assertThat(list.get("mealID").asText()).isNotBlank();
    }

    @Test
    @DisplayName("From a goal: the list is marked as a goal list")
    void fromGoal() throws Exception {
        when(openAIService.generateGroceryListFromGoal(anyString(), anyString()))
                .thenReturn("{\"title\": \"Eat more protein\", \"items\": [{\"name\": \"Chicken\", \"quantity\": 2}]}");
        User me = newUser();

        JsonNode response = ok(postJson(me, "/api/groceryLists/generate-list-from-goal",
                Map.of("goal", "Eat more protein", "username", me.name())));
        JsonNode list = details(me, response.get("listId").asText());
        assertThat(list.get("source").asText()).isEqualTo("goal");
    }

    @Test
    @DisplayName("Archiving keeps the list as it is now (checked items and all), and restoring brings it back the same")
    void archiveKeepsCheckmarks() throws Exception {
        User me = newUser();
        String listId = java.util.UUID.randomUUID().toString().toUpperCase();
        Map<String, Object> stale = Map.of("id", listId, "name", "Weekly shop", "username", me.name(), "items", java.util.List.of());
        ok(postJson(me, "/api/groceryLists/create-grocery-list", stale));

        String milk = java.util.UUID.randomUUID().toString().toUpperCase();
        String eggs = java.util.UUID.randomUUID().toString().toUpperCase();
        for (String[] item : new String[][]{{milk, "Milk"}, {eggs, "Eggs"}}) {
            ok(json(me, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post("/api/groceryLists/{id}/items", listId).param("username", me.name()),
                    Map.of("listId", listId, "id", item[0], "name", item[1], "quantity", 1, "checked", false)));
        }
        ok(as(me, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .patch("/api/groceryLists/{id}/items/{item}/toggle", listId, milk).param("username", me.name())));

        // half done, and the app sends its old copy (no items): the saved list is what gets archived,
        // along with what this trip added to grocery spending
        ok(json(me, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post("/api/groceryLists/archive/{u}", me.name()).param("spentAmount", "12.5").param("spentDate", "2026-10-11"), stale));
        JsonNode archived = null;
        for (JsonNode l : ok(getAs(me, "/api/groceryLists/archived/{u}", me.name()))) {
            if (l.get("id").asText().equals(listId)) archived = l;
        }
        assertThat(archived).isNotNull();
        assertThat(checked(archived)).isEqualTo(Map.of("Milk", true, "Eggs", false));
        assertThat(archived.get("spentAmount").asDouble()).isEqualTo(12.5);
        assertThat(archived.get("spentDate").asText()).isEqualTo("2026-10-11");

        ok(postJson(me, "/api/groceryLists/restore/" + me.name(), stale));
        JsonNode restored = details(me, listId);
        assertThat(checked(restored)).isEqualTo(Map.of("Milk", true, "Eggs", false));
        assertThat(restored.get("spentAmount").isNull()).isTrue(); // the app already asked about it
    }


    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private double price(User me, String item, int quantity, String location) throws Exception {
        return ok(postJson(me, "/api/groceryLists/estimate-grocery-cost-live", Map.of("location", location,
                "items", java.util.List.of(Map.of("name", item, "quantity", quantity))))).asDouble();
    }

    private static com.plotline.backend.service.GroceryPriceCache.PackPrice pack(double price, int count) {
        return new com.plotline.backend.service.GroceryPriceCache.PackPrice(price, count);
    }

    @Test
    @DisplayName("Grocery prices are shared and consistent: one AI estimate per item and state, refreshed after two weeks")
    void pricesAreCached() throws Exception {
        String item = "Oat Milk " + java.util.UUID.randomUUID().toString().substring(0, 6); // unique per run
        when(openAIService.estimateGroceryPack(org.mockito.ArgumentMatchers.eq(item), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(pack(3.49, 1), pack(4.29, 1));
        User me = newUser();
        User neighbor = newUser();

        assertThat(price(me, item, 2, "Columbus, Ohio")).isEqualTo(6.98);           // asks the AI once
        assertThat(price(neighbor, item.toUpperCase(), 1, "Dayton, Ohio")).isEqualTo(3.49); // same item, same state: cached
        org.mockito.Mockito.verify(openAIService, org.mockito.Mockito.times(1))
                .estimateGroceryPack(org.mockito.ArgumentMatchers.eq(item), org.mockito.ArgumentMatchers.anyString());

        // three weeks later the price is estimated again
        jdbc.update("update grocery_prices set updated_at = now() - interval '21 days' where item = ?", item.toLowerCase());
        assertThat(price(me, item, 1, "Columbus, Ohio")).isEqualTo(4.29);
    }

    @Test
    @DisplayName("An item sold in packs costs whole packs: 12 taco shells is one box of 12, not twelve boxes")
    void piecesArePricedInWholePacks() throws Exception {
        String item = "Taco Shells " + java.util.UUID.randomUUID().toString().substring(0, 6);
        when(openAIService.estimateGroceryPack(org.mockito.ArgumentMatchers.eq(item), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(pack(2.49, 12));
        User me = newUser();

        assertThat(price(me, item, 12, "Columbus, Ohio")).isEqualTo(2.49); // was 12 × 2.49 = 29.88
        assertThat(price(me, item, 1, "Columbus, Ohio")).isEqualTo(2.49);  // one shell still means buying a box
        assertThat(price(me, item, 13, "Columbus, Ohio")).isEqualTo(4.98); // two boxes
    }

    @Test
    @DisplayName("A price saved before pack counts existed is estimated again, with its pack count")
    void oldPricesWithoutAPackCountAreEstimatedAgain() throws Exception {
        String item = "Hamburger Buns " + java.util.UUID.randomUUID().toString().substring(0, 6);
        jdbc.update("insert into grocery_prices (item, region, unit_price, updated_at) values (?, 'ohio', 2.99, now())",
                item.toLowerCase());
        when(openAIService.estimateGroceryPack(org.mockito.ArgumentMatchers.eq(item), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(pack(3.19, 8));
        User me = newUser();

        assertThat(price(me, item, 8, "Columbus, Ohio")).isEqualTo(3.19); // the old row would have said 8 × 2.99
        assertThat(jdbc.queryForObject("select pack_count from grocery_prices where item = ? and region = 'ohio'",
                Integer.class, item.toLowerCase())).isEqualTo(8);
    }


    private static Map<String, Boolean> checked(JsonNode list) {
        Map<String, Boolean> result = new java.util.HashMap<>();
        for (JsonNode item : list.get("items")) result.put(item.get("name").asText(), item.get("checked").asBoolean());
        return result;
    }
}