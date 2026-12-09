package com.plotline.backend.service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.plotline.backend.service.UsdaFoods.Nutrition;

/**
 * Food search for the Nutrition page. Generic USDA foods come first, because their descriptions say
 * exactly what they are ("Beef, ground, 80% lean meat / 20% fat, raw", "Pasta, cooked"), then store
 * brands labeled with the brand. Searching everything at once used to return pages of store items all
 * named "GROUND BEEF" or "PASTA" with no lean %, raw/cooked or brand shown.
 */
@Service
public class FoodSearchService {
    private static final Logger log = LoggerFactory.getLogger(FoodSearchService.class);

    static final int GENERIC_RESULTS = 25;
    static final int BRANDED_RESULTS = 10;

    private final UsdaFoods usda;

    public FoodSearchService(UsdaFoods usda) {
        this.usda = usda;
    }

    /** generic foods (best matches first) then branded; throws if USDA can't be reached at all */
    public List<Map<String, Object>> search(String query) throws IOException {
        IOException failure = null;
        List<Map<String, Object>> generic = new ArrayList<>();
        try {
            generic = rankGeneric(query, usda.search(query, UsdaFoods.GENERIC, 50));
        } catch (IOException e) {
            failure = e;
            log.warn("Generic food search failed ({})", e.toString());
        }
        List<Map<String, Object>> branded = new ArrayList<>();
        try {
            branded = branded(usda.search(query, UsdaFoods.BRANDED, 25));
        } catch (IOException e) {
            if (failure != null) throw failure; // neither worked
            log.warn("Branded food search failed ({})", e.toString());
        }
        List<Map<String, Object>> results = new ArrayList<>(generic);
        results.addAll(branded);
        return results;
    }

    // ── generic ────────────────────────────────────────────────────────────

    /**
     * USDA's own order is weak ("rice" starts with "Dirty rice"), so: foods with every word you typed
     * first, always ahead of foods with only some of them ("Fish, salmon, baked or broiled" for "salmon baked",
     * before "Salmon salad" or "Baked beans"); among those, ones whose first word is what you typed
     * ("Rice, white, ..." for "rice", not "Dirty rice"), then fewer extra words (plain foods before mixed
     * dishes); USDA's order breaks ties. USDA files some foods under a group ("Fish, salmon, raw"): there the
     * food is the second part.
     */
    List<Map<String, Object>> rankGeneric(String query, JsonNode foods) {
        Set<String> wanted = UsdaFoods.tokens(UsdaFoods.cleanQuery(query));
        record Scored(Map<String, Object> food, double score) { }
        List<Scored> scored = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int rank = 0;
        for (JsonNode food : foods) {
            rank++;
            String description = food.path("description").asText("").strip();
            Nutrition per100 = UsdaFoods.per100g(food.path("foodNutrients"));
            if (description.isEmpty() || per100 == null || per100.calories() <= 0) continue;
            if (!seen.add(description.toLowerCase(Locale.ROOT))) continue;

            Set<String> words = UsdaFoods.tokens(description);
            double overlap = UsdaFoods.overlap(wanted, words);
            if (overlap < 0.5) continue;
            // USDA names generic foods "Beef, ground, ..." / "Rice, white, ...": the food comes first
            // (for a food filed under a group, either the group or the food counts: "fish" or "salmon")
            boolean startsWithIt = false, exactHead = false, plainHead = false;
            for (String head : List.of(description.split(",")[0].strip(), head(description))) {
                Set<String> firstWord = UsdaFoods.tokens(head.split(" ")[0]);
                startsWithIt |= !firstWord.isEmpty() && wanted.containsAll(firstWord);
                // ...and best of all, the food itself before any detail ("Rice, white, cooked" for "rice",
                // not "Rice dressing"; "Chicken breast, grilled" for "chicken breast")
                exactHead |= UsdaFoods.tokens(head).equals(wanted);
                // ...or at least a food named with nothing you didn't type ("Rice, cooked" for "rice cooked",
                // before "Rice noodles, cooked")
                Set<String> headWords = UsdaFoods.tokens(head);
                plainHead |= !headWords.isEmpty() && wanted.containsAll(headWords);
            }
            long extra = words.stream().filter(w -> !wanted.contains(w) && !GROUPS.contains(w)).count();
            // made a way you didn't ask for: "chicken breast cooked" isn't breaded tenders from the microwave
            long madeOtherwise = words.stream().filter(w -> PREPARED.contains(w) && !wanted.contains(w)).count();
            // every word you typed is worth more than all the bonuses together
            double score = overlap * 20 + (startsWithIt ? 5 : 0) + (exactHead ? 4 : 0) + (plainHead ? 2 : 0)
                    - Math.min(extra, 10) * 0.3 - madeOtherwise * 1.5 - rank * 0.01;

            scored.add(new Scored(generic(food, description, per100), score));
        }
        List<Map<String, Object>> foodsFound = scored.stream().map(Scored::food).toList();
        borrowPortions(foodsFound);
        return scored.stream()
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(GENERIC_RESULTS)
                .map(Scored::food)
                .toList();
    }

    /** ways a food is made that change it a lot, after tokens() ("breaded", "battered", "sauce") */
    static final Set<String> PREPARED = Set.of("breaded", "batter", "battered", "coated", "fried", "microwaved", "sauce",
            "glazed", "honey", "candied", "frosted", "sweetened", "creamed", "gravy", "stuffed", "dipped");

    /** a food as it comes: Foundation foods often leave this out ("Eggs, Grade A, Large, egg whole") */
    static final Set<String> AS_IT_COMES = Set.of("raw", "fresh", "uncooked");
    /** words that only say which one or what size, not how it's made */
    static final Set<String> SIZE_OR_GRADE = Set.of("grade", "aa", "large", "medium", "small", "extra", "jumbo", "whole", "organic");

    /**
     * USDA's search sends household portions only for its survey foods: "Banana, raw" has "1 banana" and
     * "1 cup", but "Bananas, raw" (SR Legacy) and "Bananas, overripe, raw" (Foundation) come with none, so
     * picking them left only g / oz / lb. A food without portions takes those of the same food in the
     * results: the same name, described with no word it doesn't have ("Banana, raw" for "Bananas, overripe,
     * raw", not "Banana, baked"); the most specific one if there are several. A food that doesn't say how
     * it's made is as it comes, so "Eggs, Grade A, Large, egg whole" takes "1 egg" from "Egg, whole, raw".
     */
    @SuppressWarnings("unchecked")
    static void borrowPortions(List<Map<String, Object>> foods) {
        for (Map<String, Object> food : foods) {
            if (!((List<Object>) food.get("portions")).isEmpty()) continue;
            String name = (String) food.get("name");
            Set<String> words = UsdaFoods.tokens(name), head = UsdaFoods.tokens(head(name));
            if (head.isEmpty()) continue;
            Map<String, Object> donor = null;
            int donorWords = -1;
            for (Map<String, Object> other : foods) {
                if (other == food || ((List<Object>) other.get("portions")).isEmpty()) continue;
                String otherName = (String) other.get("name");
                Set<String> otherWords = new HashSet<>(UsdaFoods.tokens(otherName));
                // "raw" left unsaid counts when the rest only says which one ("Grade A, Large"), not
                // when it's made into something else ("dehydrated, or banana powder")
                Set<String> rest = new HashSet<>(words);
                rest.removeAll(otherWords);
                if (SIZE_OR_GRADE.containsAll(rest)) otherWords.removeIf(w -> AS_IT_COMES.contains(w) && !words.contains(w));
                if (!UsdaFoods.tokens(head(otherName)).equals(head) || !words.containsAll(otherWords)) continue;
                if (otherWords.size() > donorWords) { donor = other; donorWords = otherWords.size(); }
            }
            if (donor != null) food.put("portions", donor.get("portions"));
        }
    }

    /** groups USDA files foods under, ahead of the food itself ("Fish, salmon, raw", "Nuts, almonds") */
    static final Set<String> GROUPS = Set.of("fish", "nut", "seed", "cereal", "beverage", "snack", "candie",
            "spice", "crustacean", "mollusk", "babyfood");

    /** the food's name: "Rice" in "Rice, white, cooked"; "salmon" in "Fish, salmon, raw" */
    static String head(String description) {
        String[] parts = description.split(",");
        String first = parts[0].strip();
        if (parts.length > 1 && GROUPS.containsAll(UsdaFoods.tokens(first)) && !UsdaFoods.tokens(first).isEmpty()) {
            return parts[1].strip();
        }
        return first;
    }

    private static Map<String, Object> generic(JsonNode food, String description, Nutrition per100) {
        List<Map<String, Object>> portions = genericPortions(food.path("foodMeasures"));
        for (Map<String, Object> p : portions) p.put("label", withNoun((String) p.get("label"), description));
        return item("usda-" + food.path("fdcId").asText(), description, null, "generic", per100, portions);
    }

    /** "1 small" says nothing on its own: "1 small tortilla" (from "Tortilla, flour") */
    static String withNoun(String label, String description) {
        if (!label.matches("(?i)1 (small|medium|large|extra large|jumbo|regular)")) return label;
        String noun = head(description).strip().toLowerCase(Locale.ROOT);
        if (noun.isEmpty()) return label;
        int last = noun.lastIndexOf(' ') + 1;
        String word = noun.substring(last);
        if (word.endsWith("oes")) word = word.substring(0, word.length() - 2);           // tomatoes → tomato
        else if (word.endsWith("ies")) word = word.substring(0, word.length() - 1);      // cookies → cookie
        else if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) word = word.substring(0, word.length() - 1);
        return label + " " + noun.substring(0, last) + word;
    }

    /**
     * The food's household portions, the one people usually eat first (the app starts there). USDA's own
     * order isn't that ("Apple, raw" lists "1 small" first). Its "Quantity not specified" weight is: it's
     * the amount people report eating when they don't say how much (200 g for an apple, which is
     * "1 medium"; 120 g for chicken breast, "1 breast"). So the portion that weighs about that goes first,
     * then the rest in USDA's order. With no such portion, USDA's order stands. "Quantity not specified"
     * itself and the "Guideline amount per ..." helpers aren't portions anyone picks.
     */
    static List<Map<String, Object>> genericPortions(JsonNode measures) {
        record Measure(String label, double grams, int rank) { }
        List<Measure> named = new ArrayList<>();
        double typical = 0;
        int i = 0;
        for (JsonNode measure : measures) {
            i++;
            String label = measure.path("disseminationText").asText("").strip();
            double grams = measure.path("gramWeight").asDouble(0);
            if (label.isEmpty() || grams <= 0) continue;
            if (label.equalsIgnoreCase("Quantity not specified")) { typical = grams; continue; }
            if (label.toLowerCase(Locale.ROOT).startsWith("guideline amount")) continue;
            if (named.stream().anyMatch(m -> m.label().equals(label))) continue;
            // no rank: after the ranked ones, in the order given
            named.add(new Measure(label, grams, measure.path("rank").asInt(1000 + i)));
        }
        named.sort(Comparator.comparingInt(Measure::rank));
        if (typical > 0) {
            double target = typical;
            named.stream()
                    .filter(m -> Math.abs(m.grams() - target) <= target * 0.1)
                    .min(Comparator.comparingDouble(m -> Math.abs(m.grams() - target))) // ties: USDA's order
                    .ifPresent(usual -> { named.remove(usual); named.add(0, usual); });
        }
        List<Map<String, Object>> portions = new ArrayList<>();
        for (Measure m : named) portions.add(portion(m.label(), m.grams()));
        return portions;
    }

    // ── branded ────────────────────────────────────────────────────────────

    private static List<Map<String, Object>> branded(JsonNode foods) {
        List<Map<String, Object>> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode food : foods) {
            if (results.size() >= BRANDED_RESULTS) break;
            Nutrition per100 = UsdaFoods.per100g(food.path("foodNutrients"));
            String name = titleCase(food.path("description").asText("").strip());
            if (name.isEmpty() || per100 == null || per100.calories() <= 0) continue;
            String brand = brand(food);
            // the same product listed several times
            if (!seen.add((name + "|" + brand + "|" + Math.round(per100.calories())).toLowerCase(Locale.ROOT))) continue;

            List<Map<String, Object>> portions = new ArrayList<>();
            double size = food.path("servingSize").asDouble(0);
            String unit = food.path("servingSizeUnit").asText("").toLowerCase(Locale.ROOT);
            if (size > 0 && (unit.equals("g") || unit.equals("grm") || unit.equals("ml"))) {
                String household = food.path("householdServingFullText").asText("").strip().toLowerCase(Locale.ROOT)
                        .replace("onz", "oz");
                String label = (household.isEmpty() ? "1 serving" : household) + " (" + Math.round(size) + " " + (unit.equals("ml") ? "ml" : "g") + ")";
                portions.add(portion(label, size)); // ml treated as g: close enough for most drinks
            }
            results.add(item("usda-" + food.path("fdcId").asText(), name, brand, "branded", per100, portions));
        }
        return results;
    }

    private static String brand(JsonNode food) {
        String name = food.path("brandName").asText("").strip();
        if (!name.isEmpty() && !name.equalsIgnoreCase("NOT A BRANDED ITEM")) return titleCase(name);
        String owner = food.path("brandOwner").asText("").strip();
        return owner.isEmpty() ? "Store brand" : owner;
    }

    /** "GROUND BEEF" → "Ground Beef" (brands often shout) */
    static String titleCase(String text) {
        if (!text.equals(text.toUpperCase(Locale.ROOT))) return text;
        StringBuilder out = new StringBuilder();
        for (String word : text.toLowerCase(Locale.ROOT).split(" ")) {
            if (out.length() > 0) out.append(' ');
            out.append(word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
        }
        return out.toString();
    }

    // ── shape ──────────────────────────────────────────────────────────────

    private static Map<String, Object> portion(String label, double grams) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("label", label);
        p.put("grams", Math.round(grams * 10) / 10.0);
        return p;
    }

    private static Map<String, Object> item(String id, String name, String brand, String kind, Nutrition per100,
                                            List<Map<String, Object>> portions) {
        Map<String, Object> per100g = new LinkedHashMap<>();
        per100g.put("calories", Math.round(per100.calories() * 10) / 10.0);
        per100g.put("protein", Math.round(per100.protein() * 10) / 10.0);
        per100g.put("carbs", Math.round(per100.carbs() * 10) / 10.0);
        per100g.put("fat", Math.round(per100.fat() * 10) / 10.0);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", id);
        item.put("name", name);
        if (brand != null) item.put("brand", brand);
        item.put("kind", kind);
        item.put("per100g", per100g);
        item.put("portions", portions);
        return item;
    }
}
