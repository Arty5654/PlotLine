package com.plotline.backend.service;

import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Grocery prices are AI estimates. Each item's price for a region is kept here (Postgres), so the
 * same item costs the same on every list and for everyone in that state, without asking the AI each
 * time. A price older than two weeks is estimated again, so prices follow real changes.
 *
 * A price is for one package as the store sells it, with how many of the item that package holds:
 * a list's "12 taco shells" is one box of 12, not twelve boxes, while "2 tomatoes" is two tomatoes.
 */
@Component
public class GroceryPriceCache {

    public static final Duration MAX_AGE = Duration.ofDays(14);

    /** a pack's price, and how many of the item it holds (1 for things sold singly or by weight) */
    public record PackPrice(double price, int count) {
        public PackPrice {
            price = Math.round(price * 100) / 100.0;
            count = Math.max(1, Math.min(count, 500)); // a nonsense count can't make the price vanish
        }

        /** the cost of `quantity` of the item: whole packs, enough to hold that many */
        public double total(int quantity) {
            int packs = (Math.max(1, quantity) + count - 1) / count;
            return price * packs;
        }
    }

    @FunctionalInterface
    public interface Estimator {
        PackPrice estimate() throws Exception;
    }

    private final JdbcTemplate jdbc;

    public GroceryPriceCache(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** the pack price of `item` in `location`, estimated (and saved) when missing or stale */
    public PackPrice packPrice(String item, String location, Estimator estimator) throws Exception {
        String key = normalizeItem(item);
        String region = region(location);
        // a price saved before pack counts existed is estimated again
        List<PackPrice> fresh = jdbc.query(
                "select unit_price, pack_count from grocery_prices where item = ? and region = ? and updated_at > ? and pack_count is not null",
                (rs, i) -> new PackPrice(rs.getDouble("unit_price"), rs.getInt("pack_count")),
                key, region, Timestamp.from(Instant.now().minus(MAX_AGE)));
        if (!fresh.isEmpty()) return fresh.get(0);

        PackPrice estimate = estimator.estimate();
        if (estimate.price() > 0) {
            jdbc.update("""
                insert into grocery_prices (item, region, unit_price, pack_count, updated_at) values (?, ?, ?, ?, now())
                on conflict (item, region) do update
                    set unit_price = excluded.unit_price, pack_count = excluded.pack_count, updated_at = now()
                """, key, region, estimate.price(), estimate.count());
        }
        return estimate;
    }

    /** "  Whole  Milk!" → "whole milk" */
    static String normalizeItem(String item) {
        return item == null ? "" : item.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}% ]", " ")
                .replaceAll("\\s+", " ").strip();
    }

    /** "Columbus, Ohio" → "ohio": prices vary by state more than by city */
    static String region(String location) {
        if (location == null || location.isBlank()) return "united states";
        String[] parts = location.split(",");
        return parts[parts.length - 1].strip().toLowerCase(Locale.ROOT);
    }
}
