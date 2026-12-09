package com.plotline.backend.features;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Budget & spending pages: budgets, logged costs, fixed costs, spending periods, subscriptions. */
class BudgetSpendingFeatureTest extends FeatureTestBase {

    private JsonNode budget(User user, String type) throws Exception {
        return ok(getAs(user, "/api/budget/{u}/{t}", user.name(), type)).get("budget");
    }

    @Test
    @DisplayName("Saving a monthly budget also saves the matching weekly budget (× 12 ÷ 52, as on the dashboard)")
    void monthlyBudgetScalesToWeekly() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/budget", Map.of("username", me.name(), "type", "monthly",
                "budget", Map.of("Rent", 1200.0, "Food", 400.0))));

        assertThat(budget(me, "monthly").get("Rent").asDouble()).isEqualTo(1200.0);
        assertThat(budget(me, "weekly").get("Rent").asDouble()).isCloseTo(276.92, org.assertj.core.data.Offset.offset(0.01));
        assertThat(budget(me, "weekly").get("Food").asDouble()).isCloseTo(92.31, org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    @DisplayName("Budget categories with accents or emoji survive saving")
    void nonAsciiCategories() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/budget", Map.of("username", me.name(), "type", "monthly",
                "budget", Map.of("Café ☕", 60.0, "🍕 Food", 300.0))));

        JsonNode saved = budget(me, "monthly");
        assertThat(saved.get("Café ☕").asDouble()).isEqualTo(60.0);
        assertThat(saved.get("🍕 Food").asDouble()).isEqualTo(300.0);
    }

    @Test
    @DisplayName("Invalid budget type or missing budget is rejected")
    void budgetValidation() throws Exception {
        User me = newUser();
        call(postJson(me, "/api/budget", Map.of("username", me.name(), "type", "yearly", "budget", Map.of("Rent", 1.0))), 400);
        Map<String, Object> noBudget = new LinkedHashMap<>();
        noBudget.put("username", me.name());
        noBudget.put("type", "monthly");
        call(postJson(me, "/api/budget", noBudget), 400);
    }

    @Test
    @DisplayName("AI budget generation turns the quiz answers into a saved budget")
    void aiBudgetFromQuiz() throws Exception {
        when(openAIService.generateBudget(anyString()))
                .thenReturn("{\"Rent\": 1000, \"Groceries\": 350, \"Savings\": 300}");
        when(openAIService.generateResponseLocalTaxes(anyString())).thenReturn("0.05");
        User me = newUser();

        Map<String, Object> quiz = new LinkedHashMap<>();
        quiz.put("username", me.name());   // same keys BudgetQuizView sends
        quiz.put("yearlyIncome", 60000);
        quiz.put("401(k) Contribution", 5);
        quiz.put("primaryGoal", "Build savings");
        quiz.put("savingsPriority", "Medium");
        quiz.put("housingSituation", "Renting");
        quiz.put("carOwnership", "No car");
        quiz.put("eatingOutFrequency", "Sometimes");
        quiz.put("useDeviceLocation", false);
        quiz.put("hasDebt", false);
        quiz.put("city", "Cleveland");
        quiz.put("state", "Ohio");
        quiz.put("dependents", 0);
        quiz.put("spendingStyle", "Medium");
        quiz.put("debts", Map.of());
        quiz.put("knownCosts", Map.of());
        quiz.put("categories", List.of("Rent", "Groceries", "Savings"));
        JsonNode generated = ok(postJson(me, "/api/llm/budget", quiz));

        assertThat(generated.toString()).contains("Rent");
        assertThat(budget(me, "monthly").has("Rent")).isTrue();
    }

    @Test
    @DisplayName("Logging dated costs adds up by day and by month")
    void datedCostsAddUp() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "monthly",
                "date", "2026-10-03", "costs", Map.of("Food", 12.5))));
        ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "monthly",
                "date", "2026-10-03", "costs", Map.of("Food", 7.5, "Gas", 30))));
        ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "monthly",
                "date", "2026-10-15", "costs", Map.of("Food", 10))));

        JsonNode month = ok(getAs(me, "/api/costs/monthly/{u}", me.name()).param("month", "2026-10"));
        assertThat(month.get("days").get("2026-10-03").get("Food").asDouble()).isEqualTo(20.0);
        assertThat(month.get("totals").get("Food").asDouble()).isEqualTo(30.0);
        assertThat(month.get("totals").get("Gas").asDouble()).isEqualTo(30.0);
    }

    @Test
    @DisplayName("Fixed costs (rent, phone bill) are listed and counted in the month's totals until deleted")
    void fixedCosts() throws Exception {
        User me = newUser();
        JsonNode fixed = ok(postJson(me, "/api/costs/fixed/" + me.name(), Map.of("category", "Rent", "amount", 950)));
        assertThat(fixed.toString()).contains("Rent");
        String id = fixed.get(0).get("id").asText();

        JsonNode month = ok(getAs(me, "/api/costs/monthly/{u}", me.name()).param("month", java.time.YearMonth.now().toString()));
        assertThat(month.get("totals").get("Rent").asDouble()).isEqualTo(950.0);
        assertThat(month.get("fixedCosts")).hasSize(1);

        ok(deleteAs(me, "/api/costs/fixed/{u}/{id}", me.name(), id));
        assertThat(ok(getAs(me, "/api/costs/fixed/{u}", me.name()))).isEmpty();
    }

    @Test
    @DisplayName("Spending for a date range: save, read back, clear")
    void spendingRange() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/spending", Map.of("username", me.name(), "startDate", "2026-10-01",
                "endDate", "2026-10-07", "spending", Map.of("Food", 55.0))));

        JsonNode saved = ok(getAs(me, "/api/spending/{u}/{s}/{e}", me.name(), "2026-10-01", "2026-10-07"));
        assertThat(saved.toString()).contains("55");

        ok(deleteAs(me, "/api/spending/{u}/{s}/{e}", me.name(), "2026-10-01", "2026-10-07"));
    }

    @Test
    @DisplayName("Subscriptions: save, list, delete one")
    void subscriptions() throws Exception {
        User me = newUser();
        Map<String, Object> netflix = Map.of("name", "Netflix", "cost", "15.49", "dueDate", "2026-10-20T00:00:00.000Z");
        Map<String, Object> spotify = Map.of("name", "Spotify", "cost", "11.99", "dueDate", "2026-10-05T00:00:00.000Z");
        ok(postJson(me, "/api/subscriptions", Map.of("username", me.name(),
                "subscriptions", Map.of("Netflix", netflix, "Spotify", spotify))));

        JsonNode listed = ok(getAs(me, "/api/subscriptions/{u}", me.name()));
        assertThat(listed.toString()).contains("Netflix", "Spotify");

        ok(deleteAs(me, "/api/subscriptions/{u}/{name}", me.name(), "Netflix"));
        assertThat(ok(getAs(me, "/api/subscriptions/{u}", me.name())).toString()).doesNotContain("Netflix").contains("Spotify");
    }

    @Test
    @DisplayName("Subscription trophy: earned at 5 subscriptions, announced once, kept after removing one")
    void subscriptionTrophy() throws Exception {
        User me = newUser();
        // accounts made before the fix have the misspelled id, which nothing ever awarded
        String key = "users/" + me.name().toLowerCase() + "/trophies.json";
        ok(getAs(me, "/profile/get-trophies").param("username", me.name()));
        String stored = new String(s3.getObjectAsBytes(b -> b.bucket("plotline-database-bucket").key(key)).asByteArray());
        s3.putObject(b -> b.bucket("plotline-database-bucket").key(key),
                software.amazon.awssdk.core.sync.RequestBody.fromString(stored.replace("subscription-spender", "subcription-spender")));

        Map<String, Object> subs = new java.util.LinkedHashMap<>();
        for (String name : List.of("Netflix", "Spotify", "Hulu", "iCloud", "Gym")) {
            subs.put(name, Map.of("name", name, "cost", "9.99", "dueDate", "2026-10-20T00:00:00.000Z"));
        }
        ok(postJson(me, "/api/subscriptions", Map.of("username", me.name(), "subscriptions", subs)));
        ok(postJson(me, "/api/subscriptions", Map.of("username", me.name(), "subscriptions", subs))); // saved again
        ok(deleteAs(me, "/api/subscriptions/{u}/{name}", me.name(), "Gym"));

        JsonNode trophy = null;
        for (JsonNode t : ok(getAs(me, "/profile/get-trophies").param("username", me.name()))) {
            assertThat(t.get("id").asText()).isNotEqualTo("subcription-spender");
            if (t.get("id").asText().equals("subscription-spender")) trophy = t;
        }
        assertThat(trophy).isNotNull();
        assertThat(trophy.get("level").asInt()).isEqualTo(1);
        assertThat(trophy.get("progress").asInt()).isEqualTo(4);

        String chat = ok(getAs(me, "/chat/get-feed").param("userId", me.name())).toString();
        assertThat(chat.split("Subscription Maxxer", -1)).hasSize(2); // one announcement
    }

    @Test
    @DisplayName("Recurring charge detection spots a monthly subscription; snoozing hides it")
    void recurringCharges() throws Exception {
        User me = newUser();
        List<Map<String, Object>> charges = List.of(
                Map.of("name", "Netflix", "amount", 15.49, "date", "2026-07-12"),
                Map.of("name", "Netflix", "amount", 15.49, "date", "2026-08-12"),
                Map.of("name", "Netflix", "amount", 15.49, "date", "2026-09-12"),
                Map.of("name", "Corner Store", "amount", 4.20, "date", "2026-09-02"));
        JsonNode result = ok(postJson(me, "/api/subscriptions/recurring/analyze",
                Map.of("username", me.name(), "remindAfterMonths", 2, "charges", charges)));

        JsonNode prompts = result.get("prompts");
        assertThat(prompts.toString()).contains("Netflix").doesNotContain("Corner Store");
        String snoozeKey = prompts.get(0).get("snoozeKey").asText();

        ok(postJson(me, "/api/subscriptions/recurring/snooze",
                Map.of("username", me.name(), "snoozeKey", snoozeKey, "months", 2)));
        JsonNode after = ok(postJson(me, "/api/subscriptions/recurring/analyze",
                Map.of("username", me.name(), "remindAfterMonths", 2, "charges", charges)));
        assertThat(after.get("prompts").toString()).doesNotContain("Netflix");
    }

    @Test
    @DisplayName("Another user's budget and spending are off limits")
    void ownDataOnly() throws Exception {
        User me = newUser();
        User other = newUser();
        call(getAs(me, "/api/budget/{u}/{t}", other.name(), "monthly"), 403);
        call(getAs(me, "/api/costs/monthly/{u}", other.name()).param("month", "2026-10"), 403);
        call(postJson(me, "/api/costs/add-dated", Map.of("username", other.name(), "type", "monthly",
                "date", "2026-10-03", "costs", Map.of("Food", 1))), 403);
    }

    @Test
    @DisplayName("Receipt scan: the AI's categories are logged as that day's costs")
    void receiptScan() throws Exception {
        when(openAIService.analyzeReceiptFromImage(anyString()))
                .thenReturn("```json\n{\"Groceries\": 23.40, \"Household\": 6.10}\n```");
        User me = newUser();
        org.springframework.mock.web.MockMultipartFile photo =
                new org.springframework.mock.web.MockMultipartFile("image", "receipt.jpg", "image/jpeg", new byte[]{1, 2, 3});

        JsonNode result = ok(as(me, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .multipart("/api/costs/upload-receipt").file(photo).param("username", me.name()).param("date", "2026-10-04")));
        assertThat(result.get("_addedCosts").get("Groceries").asDouble()).isEqualTo(23.40);

        JsonNode month = ok(getAs(me, "/api/costs/monthly/{u}", me.name()).param("month", "2026-10"));
        assertThat(month.get("days").get("2026-10-04").get("Groceries").asDouble()).isEqualTo(23.40);
        assertThat(month.get("totals").get("Household").asDouble()).isEqualTo(6.10);
    }

    @Test
    @DisplayName("Linked banks: with no bank connected the account list is empty")
    void noLinkedBanks() throws Exception {
        User me = newUser();
        assertThat(ok(getAs(me, "/api/plaid/accounts").param("username", me.name()))).isEmpty();
    }

    @Test
    @DisplayName("Subscriptions: none saved gives {}, but an unreadable file is an error, not \"none\" (BUGS.md #5)")
    void subscriptionsErrorIsNotEmpty() throws Exception {
        User me = newUser();
        assertThat(ok(getAs(me, "/api/subscriptions/{u}", me.name())).toString()).isEqualTo("{}");

        s3.putObject(b -> b.bucket("plotline-database-bucket").key("users/" + me.name() + "/subscriptions.json"),
                software.amazon.awssdk.core.sync.RequestBody.fromString("not json"));
        call(getAs(me, "/api/subscriptions/{u}", me.name()), 500);
    }

    @Test
    @DisplayName("\"Spent this week\" starts from zero each week (it used to be a running total that never reset)")
    void weeklySpendingResetsEachWeek() throws Exception {
        User me = newUser();
        // categories saved by the budget quiz still show, at 0
        ok(postJson(me, "/api/costs", Map.of("username", me.name(), "type", "weekly",
                "costs", Map.of("Groceries", 0.0, "Gas", 0.0))));
        // last week's trip and this week's trip (week of Sunday 2026-10-11)
        for (Object[] trip : new Object[][]{{"2026-10-07", 40.0}, {"2026-10-12", 25.5}}) {
            for (String type : List.of("weekly", "monthly")) {
                ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", type,
                        "date", trip[0], "costs", Map.of("Groceries", trip[1]))));
            }
        }

        JsonNode thisWeek = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-14")).get("costs");
        assertThat(thisWeek.get("Groceries").asDouble()).isEqualTo(25.5);
        assertThat(thisWeek.get("Gas").asDouble()).isZero();

        JsonNode lastWeek = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-08")).get("costs");
        assertThat(lastWeek.get("Groceries").asDouble()).isEqualTo(40.0);

        JsonNode nextWeek = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-19")).get("costs");
        assertThat(nextWeek.get("Groceries").asDouble()).isZero();

        JsonNode october = ok(getAs(me, "/api/costs/{u}/monthly", me.name()).param("date", "2026-10-31")).get("costs");
        assertThat(october.get("Groceries").asDouble()).isEqualTo(65.5);
    }

    @Test
    @DisplayName("Undoing a receipt takes its amounts off the week and the month; if it can't, the app is told")
    void undoReceipt() throws Exception {
        User me = newUser();
        for (String type : List.of("weekly", "monthly")) {
            ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", type,
                    "date", "2026-10-12", "costs", Map.of("Groceries", 28.23, "Household", 5.0))));
        }
        ok(postJson(me, "/api/costs/undo-receipt", Map.of("username", me.name(), "date", "2026-10-12",
                "costs", Map.of("Groceries", 28.23))));
        JsonNode week = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(week.path("Groceries").asDouble()).isZero();
        assertThat(week.get("Household").asDouble()).isEqualTo(5.0);
        JsonNode month = ok(getAs(me, "/api/costs/{u}/monthly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(month.path("Groceries").asDouble()).isZero();

        // nothing saved yet for that week: nothing to take off, and that's fine
        ok(postJson(me, "/api/costs/undo-receipt", Map.of("username", me.name(), "date", "2026-03-04",
                "costs", Map.of("Groceries", 10.0))));

        // a file that can't be read used to be treated as empty, so the undo "worked" and the app then
        // added the edited amounts on top of the old ones
        s3.putObject(b -> b.bucket("plotline-database-bucket").key("users/" + me.name() + "/costs/weekly/2026-W42.json"),
                software.amazon.awssdk.core.sync.RequestBody.fromString("not json"));
        call(postJson(me, "/api/costs/undo-receipt", Map.of("username", me.name(), "date", "2026-10-12",
                "costs", Map.of("Household", 5.0))), 500);
    }

    @Test
    @DisplayName("A grocery trip sent again with the same entryId (a retry) is only counted once")
    void groceryTripCountsOnce() throws Exception {
        User me = newUser();
        Map<String, Object> trip = Map.of("username", me.name(), "date", "2026-10-12",
                "costs", Map.of("Groceries", 42.0), "entryId", "grocery-trip-A");
        for (String type : List.of("weekly", "monthly")) {
            Map<String, Object> body = new java.util.HashMap<>(trip);
            body.put("type", type);
            assertThat(ok(postJson(me, "/api/costs/add-dated", body)).get("alreadyAdded").asBoolean()).isFalse();
        }
        // the weekly half went through again, the monthly one too: neither counts twice
        for (String type : List.of("weekly", "monthly")) {
            Map<String, Object> body = new java.util.HashMap<>(trip);
            body.put("type", type);
            assertThat(ok(postJson(me, "/api/costs/add-dated", body)).get("alreadyAdded").asBoolean()).isTrue();
        }
        // another trip the same day still counts
        ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "weekly", "date", "2026-10-12",
                "costs", Map.of("Groceries", 8.0), "entryId", "grocery-trip-B")));
        // and without an id (receipts, older apps) every add counts, as before
        ok(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "weekly", "date", "2026-10-12",
                "costs", Map.of("Groceries", 1.0))));

        JsonNode week = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(week.get("Groceries").asDouble()).isEqualTo(51.0);
        JsonNode month = ok(getAs(me, "/api/costs/{u}/monthly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(month.get("Groceries").asDouble()).isEqualTo(42.0);
    }

    @Test
    @DisplayName("Adding to a week whose file can't be read fails, instead of saving over what was spent")
    void addDoesNotOverwriteUnreadableWeek() throws Exception {
        User me = newUser();
        String key = "users/" + me.name() + "/costs/weekly/2026-W42.json";
        s3.putObject(b -> b.bucket("plotline-database-bucket").key(key),
                software.amazon.awssdk.core.sync.RequestBody.fromString("not json"));
        call(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "weekly", "date", "2026-10-12",
                "costs", Map.of("Groceries", 5.0))), 500);
        assertThat(new String(s3.getObjectAsBytes(b -> b.bucket("plotline-database-bucket").key(key)).asByteArray()))
                .isEqualTo("not json"); // left alone
    }

    @Test
    @DisplayName("Saving a day on Monthly Costs with an amount set to 0 clears it, from the month and the week")
    void zeroClearsADay() throws Exception {
        User me = newUser();
        ok(postJson(me, "/api/costs/merge-dated", Map.of("username", me.name(), "type", "monthly", "date", "2026-10-12",
                "costs", Map.of("Eating Out", 12.0, "Gas", 30.0))));
        // what the app sends now when Eating Out is cleared: every category on screen, 0 included
        ok(postJson(me, "/api/costs/merge-dated", Map.of("username", me.name(), "type", "monthly", "date", "2026-10-12",
                "costs", Map.of("Eating Out", 0.0, "Gas", 30.0))));

        JsonNode month = ok(getAs(me, "/api/costs/{u}/monthly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(month.path("Eating Out").asDouble()).isZero();
        assertThat(month.get("Gas").asDouble()).isEqualTo(30.0);
        JsonNode week = ok(getAs(me, "/api/costs/{u}/weekly", me.name()).param("date", "2026-10-12")).get("costs");
        assertThat(week.path("Eating Out").asDouble()).isZero();
        assertThat(week.get("Gas").asDouble()).isEqualTo(30.0);
    }
}
