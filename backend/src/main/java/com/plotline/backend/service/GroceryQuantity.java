package com.plotline.backend.service;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * An AI-written grocery item's quantity is how many to buy, and a price is that many items (whole
 * packs of them). The AI sometimes puts the recipe amount there instead: "Ricotta cheese, 15, '15 oz
 * container'" was priced as fifteen tubs, "Mozzarella, 2, '2 cups shredded'" as two bags. When the
 * quantity is the same number as a small measure in the notes (ounces, grams, cups, spoons, cloves...),
 * it's an amount, not a count, so the item is one package.
 *
 * Pounds, gallons and the like are left alone: "2, '2 pounds'" of chicken is about two packs.
 */
public final class GroceryQuantity {

    private GroceryQuantity() { }

    private static final Pattern AMOUNT = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*-?\\s*"
            + "(fl\\.?\\s*oz|oz|ounces?|g|grams?|mg|ml|milliliters?|millilitres?|cups?|tbsps?|tablespoons?|tsps?|teaspoons?"
            + "|cloves?|slices?|sprigs?|pinch(?:es)?|dash(?:es)?|stalks?|leaves)\\b",
            Pattern.CASE_INSENSITIVE);

    /** how many to buy: the quantity, or 1 when the quantity is really an amount from the notes */
    public static int toBuy(int quantity, String notes) {
        int q = Math.max(1, quantity);
        if (q == 1 || notes == null || notes.isBlank()) return q;
        Matcher m = AMOUNT.matcher(notes.toLowerCase(Locale.ROOT));
        while (m.find()) {
            double amount = Double.parseDouble(m.group(1));
            if (q == Math.round(amount) || q == (int) Math.ceil(amount)) return 1;
        }
        return q;
    }

    /**
     * Things counted by the piece but sold in packs: the price is for whole packs, so the note names the
     * pack ("1 egg" was priced as a carton of 12 and read as one egg). Matches the price estimator's counts.
     */
    private record Pack(Pattern name, Pattern noun, String unit, String units, int count) { }

    private static final java.util.List<Pack> PACKS = java.util.List.of(
            new Pack(Pattern.compile("(?i)^(?!.*(noodle|plant|nog|roll|substitute|white|yolk|replacer)).*\\beggs?\\b"),
                    Pattern.compile("eggs?"), "carton", "cartons", 12),
            new Pack(Pattern.compile("(?i)\\btaco shells?\\b"), Pattern.compile("(taco )?shells?"), "box", "boxes", 12),
            new Pack(Pattern.compile("(?i)\\b(hamburger|burger|hot dog|hotdog) buns?\\b"),
                    Pattern.compile("((hamburger|burger|hot dog|hotdog) )?buns?"), "bag", "bags", 8),
            new Pack(Pattern.compile("(?i)\\btortillas?\\b"), Pattern.compile("((flour|corn) )?tortillas?"), "pack", "packs", 10));

    /**
     * The note for an item sold in packs ("1 carton (12), need 6"), keeping any other words from the AI's
     * note ("large; 1 carton (12), need 6"); other items' notes are returned as they are.
     */
    public static String packNote(String name, int quantity, String notes) {
        String current = notes == null ? "" : notes.strip();
        if (name == null) return current;
        for (Pack pack : PACKS) {
            if (!pack.name().matcher(name).find()) continue;
            String lower = current.toLowerCase(Locale.ROOT);
            if (lower.contains(pack.unit()) || lower.contains(pack.units())) return current;   // already says it
            int q = Math.max(1, quantity);
            int packs = (q + pack.count() - 1) / pack.count();
            String note = packs == 1 ? "1 " + pack.unit() + " (" + pack.count() + ")"
                    : packs + " " + pack.units() + " (" + pack.count() + " each)";
            if (q < packs * pack.count()) note += ", need " + q;
            // a note that's only the count ("1 egg", "6 large eggs") is replaced; anything else is kept
            boolean onlyCount = current.isEmpty() || Pattern.compile(
                    "(?i)^\\d+\\s*(large|medium|small|extra[- ]large|jumbo|fresh|soft|hard)?\\s*" + pack.noun().pattern() + "$")
                    .matcher(current).matches();
            return onlyCount ? note : current + "; " + note;
        }
        return current;
    }

    /** fixes every item's "quantity" (and a packed item's note) in an AI items array, in place */
    public static void normalize(JsonNode items) {
        if (items == null || !items.isArray()) return;
        for (JsonNode node : items) {
            if (!(node instanceof ObjectNode item) || !item.has("quantity")) continue;
            int quantity = item.get("quantity").asInt(1);
            String notes = item.path("notes").asText("");
            int toBuy = toBuy(quantity, notes);
            item.put("quantity", toBuy);
            String note = packNote(item.path("name").asText(null), toBuy, notes);
            if (!note.equals(notes.strip())) item.put("notes", note);
        }
    }
}
