package com.plotline.backend.controller;

import com.plotline.backend.costs.CostType;
import com.plotline.backend.util.ErrorMessages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plotline.backend.dto.WeeklyMonthlyCostRequest;
import com.plotline.backend.service.S3Service;
import com.plotline.backend.service.OpenAIService;
import static com.plotline.backend.util.UsernameUtils.normalize;

import io.jsonwebtoken.io.IOException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.MediaType;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;

import java.time.DayOfWeek;
import java.time.YearMonth;
import java.time.temporal.WeekFields;
import java.math.BigDecimal;
import java.math.RoundingMode;


@RestController
@RequestMapping("/api/costs")
public class WeeklyMonthlyCostController {
    private static final Logger log = LoggerFactory.getLogger(WeeklyMonthlyCostController.class);


    @Autowired
    private S3Service s3Service;

    @Autowired
    private OpenAIService openAIService;

    @Autowired
    private com.plotline.backend.service.UserProfileService userProfileService;

    @Autowired
    private com.plotline.backend.service.CostsService costsService;

    /** fixed monthly costs, counted once (see FixedCosts) */
    @Autowired
    private com.plotline.backend.service.FixedCosts fixedCostsStore;

    @PostMapping
    public ResponseEntity<String> saveWeeklyMonthlyCosts(@RequestBody WeeklyMonthlyCostRequest request) {
        String type = CostType.parse(request.getType());
        if (type == null) return ResponseEntity.badRequest().body(CostType.INVALID);
        request.setType(type);
        try {
            String normUser = normalize(request.getUsername());
            // Ensure all costs are stored as Double
            //request.getCosts().replaceAll((k, v) -> Double.valueOf(String.valueOf(v)));
 
            // Convert request object to JSON string
            String jsonData = new ObjectMapper().writeValueAsString(request);

            // Convert string to InputStream for S3 upload
            ByteArrayInputStream inputStream = new ByteArrayInputStream(jsonData.getBytes(StandardCharsets.UTF_8));

            // Generate a unique S3 key per user
            String key = "users/" + normUser + "/" + request.getType() + "_costs.json";

            // Upload the file to S3 using S3Service
            //s3Service.uploadFile(key, inputStream, jsonData.length());
            //updateWeeklyCosts(request.getUsername(), request.getCosts());
            overwriteCosts(normUser, request.getType(), request.getCosts());

            return ResponseEntity.ok("Weekly/Monthly costs saved successfully.");
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ErrorMessages.GENERIC);
        }
    }

    /**
     * This week's (or month's) spending by category, e.g. the grocery budget card's "spent this week".
     * Amounts come from the dated costs for the period containing `date` (the person's today;
     * defaults to the server's), so they start from zero each week. The categories in the old
     * running-total file (users/<u>/weekly_costs.json, which never reset) are still listed, at 0
     * when nothing was spent, because receipt scanning offers them.
     */
    @GetMapping("/{username}/{type}")
    public ResponseEntity<String> getWeeklyMonthlyCosts(@PathVariable String username, @PathVariable String type,
                                                        @RequestParam(required = false) String date) {
        String normUser = normalize(username);
        String costType = CostType.parse(type);
        if (costType == null) return ResponseEntity.badRequest().body(CostType.INVALID);
        try {
            return ResponseEntity.ok(currentPeriodCosts(normUser, costType,
                    date != null ? LocalDate.parse(date) : LocalDate.now()));
        } catch (Exception e) {
            log.error("Reading {} costs for {} failed", costType, normUser, e);
            return ResponseEntity.status(500).body(ErrorMessages.GENERIC);
        }
    }


    @DeleteMapping("/{username}/{type}")
    public ResponseEntity<String> deleteWeeklyMonthlyCosts(@PathVariable String username, @PathVariable String type) {
        type = CostType.parse(type);
        if (type == null) return ResponseEntity.badRequest().body(CostType.INVALID);
        try {
            String normUser = normalize(username);
            // Generate key to delete
            String key = "users/" + normUser + "/" + type + "_costs.json";

            // Delete file from S3
            s3Service.deleteFile(key);

            return ResponseEntity.ok("Deleted " + type + " costs for " + username);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ErrorMessages.GENERIC);
        }
    }

    @PostMapping("/upload-receipt")
    public ResponseEntity<Map<String, Object>> handleReceiptUpload(
            @RequestParam("image") MultipartFile image,
            @RequestParam("username") String username,
            @RequestParam(value = "date", required = false) String dateStr) {
        try {
            String normUser = normalize(username);

            // Convert image to base64 for GPT-4o Vision
            byte[] imageBytes = image.getBytes();
            String base64Image = java.util.Base64.getEncoder().encodeToString(imageBytes);

            log.debug("Sending receipt image to GPT-4o Vision (size: {} bytes)", imageBytes.length);

            // Use GPT-4o Vision to analyze the receipt directly (much more accurate than OCR)
            String response = openAIService.analyzeReceiptFromImage(base64Image);
            log.debug("GPT-4o Vision Response:\n{}", response);

            // Clean up response to parse (remove markdown code blocks if present)
            String cleanedJson = response
                .replaceAll("(?s)```json\\s*", "")  // remove ```json
                .replaceAll("(?s)```", "")          // remove closing ```
                .trim();

            // Parse the JSON result
            Map<String, Object> result = new ObjectMapper().readValue(cleanedJson, new TypeReference<>() {});

            // Check for error in response
            if (result.containsKey("error")) {
                return ResponseEntity.status(500).body(result);
            }

            // Extract numeric values for updating costs
            Map<String, Double> parsed = result.entrySet().stream()
                    .filter(e -> e.getValue() instanceof Number)
                    .map(e -> Map.entry(e.getKey(), ((Number) e.getValue()).doubleValue()))
                    .filter(e -> e.getValue() > 0) // prevent 0 values from being passed into updates
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

            // Update both weekly and monthly dated costs (use client date if provided)
            LocalDate today = (dateStr != null && !dateStr.isBlank())
                ? LocalDate.parse(dateStr)
                : LocalDate.now();
            updateDatedCosts(normUser, "weekly", today, parsed);
            updateDatedCosts(normUser, "monthly", today, parsed);

            log.debug("Receipt processed successfully: {}", result);

            // Return the parsed costs so iOS can use them for undo/edit
            Map<String, Object> responseWithMeta = new HashMap<>(result);
            responseWithMeta.put("_addedCosts", parsed);
            responseWithMeta.put("_date", today.toString());
            return ResponseEntity.ok(responseWithMeta);

        } catch (Exception e) {
            log.error("handleReceiptUpload failed", e);
            Map<String, Object> error = new HashMap<>();
            error.put("error", ErrorMessages.GENERIC);
            return ResponseEntity.status(500).body(error);
        }
    }

    private String currentPeriodCosts(String normUser, String type, LocalDate day) throws Exception {
        Map<String, Double> costs = new LinkedHashMap<>();
        try {
            Map<String, Object> old = new ObjectMapper().readValue(
                    s3Service.downloadFile("users/" + normUser + "/" + CostType.require(type) + "_costs.json"), new TypeReference<>() {});
            if (old.get("costs") instanceof Map<?, ?> categories) {
                for (Object category : categories.keySet()) costs.put(String.valueOf(category), 0.0);
            }
        } catch (Exception e) {
            // no categories saved yet
        }
        String periodKey = "weekly".equals(type) ? weekKey(day) : monthKey(day);
        Map<String, Object> period = loadJsonOrEmpty("users/%s/costs/%s/%s.json".formatted(normUser, CostType.require(type), periodKey));
        if (period.get("totals") instanceof Map<?, ?> totals) {
            for (var entry : totals.entrySet()) {
                if (entry.getValue() instanceof Number n) costs.put(String.valueOf(entry.getKey()), round2(n.doubleValue()));
            }
        }
        return new ObjectMapper().writeValueAsString(Map.of("username", normUser, "type", type, "costs", costs));
    }

    private void overwriteCosts(String username, String type,
                            Map<String, Double> newCosts) throws Exception {
        String normUser = normalize(username);
        Map<String, Object> data = Map.of(
            "username", normUser,
            "type",     type,
            "costs",    newCosts
        );

        String key = "users/" + normUser + "/" + CostType.require(type) + "_costs.json";
        String json = new ObjectMapper().writeValueAsString(data);
        s3Service.uploadFile(key,
            new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
            json.length());
    }


    private void mergeCosts(String username,
        String type,
        Map<String, Double> delta) throws Exception {

        String normUser = normalize(username);
        String key = "users/" + normUser + "/" + CostType.require(type) + "_costs.json";

        // 1.  Load existing file (or create an empty shell)
        Map<String,Object> data;
        try {
        byte[] raw = s3Service.downloadFile(key);
        data = new ObjectMapper().readValue(raw, new TypeReference<>() {});
        } catch (Exception e) {           // file doesn’t exist yet
        data = new HashMap<>();
        data.put("username", normUser);
        data.put("type",     type);
        data.put("costs",    new HashMap<String,Double>());
        }

        // 2.  Merge the delta
        @SuppressWarnings("unchecked")
        Map<String,Double> costs = (Map<String,Double>) data.get("costs");
        for (var entry : delta.entrySet()) {
        String  cat   = entry.getKey();
        double  add   = entry.getValue();
        costs.put(cat, costs.getOrDefault(cat, 0.0) + add);
        }
        data.put("costs", costs);

        // 3.  Save back to S3
        String json = new ObjectMapper().writeValueAsString(data);
        s3Service.uploadFile(
        key,
        new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),
        json.length()
        );
        }

        /** Convenience wrapper kept for receipt-scanner code */
        private void updateWeeklyCosts(String username, Map<String,Double> delta){
        try { mergeCosts(normalize(username), "weekly", delta); }
        catch (Exception e){                       // you can log if you like
        log.error("merge error: {}", e.getMessage());
        }
    }

    /**
     * Update dated costs (weekly or monthly) by adding delta values.
     * This creates the category if it doesn't exist.
     */
    private void updateDatedCosts(String username, String type, LocalDate date, Map<String, Double> delta) throws Exception {
        updateDatedCosts(username, type, date, delta, null);
    }

    /**
     * Adds to a day's costs. With an {@code entryId} (one grocery trip, say) it's added only once: the
     * period file remembers the ids it has counted, so the app can safely retry after a failure.
     * Throws if the file can't be read or saved, so a failed add isn't reported as done.
     * @return false if this entryId was already counted (nothing changed)
     */
    private boolean updateDatedCosts(String username, String type, LocalDate date, Map<String, Double> delta,
                                     String entryId) throws Exception {
        String periodKey = "weekly".equalsIgnoreCase(type) ? weekKey(date) : monthKey(date);
        String key = "users/%s/costs/%s/%s.json".formatted(username, CostType.require(type), periodKey);

        log.debug("[DEBUG] updateDatedCosts: Loading from S3 key: {}", key);
        // only a file that isn't there yet starts empty: starting from empty after a failed read
        // would save over everything already spent this week or month
        Map<String, Object> period = loadJsonOrEmptyIfMissing(key);
        log.debug("[DEBUG] Loaded period: {}", period);

        List<Object> entries = new ArrayList<>();
        if (period.get("entries") instanceof List<?> saved) entries.addAll(saved);
        if (entryId != null) {
            if (entries.contains(entryId)) return false; // already counted: a retry
            entries.add(entryId);
            period.put("entries", entries);
        }

        // Initialize fields if new
        period.putIfAbsent("periodKey", periodKey);
        period.putIfAbsent("days", new LinkedHashMap<String, Object>());
        period.putIfAbsent("totals", new LinkedHashMap<String, Object>());

        @SuppressWarnings("unchecked")
        Map<String, Object> days = (Map<String, Object>) period.get("days");
        @SuppressWarnings("unchecked")
        Map<String, Object> totals = (Map<String, Object>) period.get("totals");

        log.debug("[DEBUG] Current totals before update: {}", totals);

        String dayKey = date.toString();
        @SuppressWarnings("unchecked")
        Map<String, Object> dayCostsRaw = (Map<String, Object>) days.getOrDefault(dayKey, new LinkedHashMap<>());

        log.debug("[DEBUG] Current day costs for {}: {}", dayKey, dayCostsRaw);
        log.debug("[DEBUG] Delta to add: {}", delta);

        // Add delta to day's costs
        for (var entry : delta.entrySet()) {
            String cat = entry.getKey();
            double addAmount = round2(entry.getValue());

            double currentDay = 0.0;
            Object dayVal = dayCostsRaw.get(cat);
            if (dayVal instanceof Number) {
                currentDay = round2(((Number) dayVal).doubleValue());
            }
            dayCostsRaw.put(cat, round2(currentDay + addAmount));
        }
        days.put(dayKey, dayCostsRaw);

        // Recalculate totals from ALL day entries (bulletproof — no drift)
        totals.clear();
        for (var dayEntry : days.values()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> dc = (Map<String, Object>) dayEntry;
            for (var ce : dc.entrySet()) {
                if (ce.getValue() instanceof Number) {
                    double val = ((Number) ce.getValue()).doubleValue();
                    double cur = 0.0;
                    Object existing = totals.get(ce.getKey());
                    if (existing instanceof Number) cur = ((Number) existing).doubleValue();
                    totals.put(ce.getKey(), round2(cur + val));
                }
            }
        }

        // Store start/end for weekly/monthly
        if ("weekly".equalsIgnoreCase(type)) {
            LocalDate start = date.minusDays((date.getDayOfWeek().getValue() % 7));
            LocalDate end = start.plusDays(6);
            period.put("start", start.toString());
            period.put("end", end.toString());
        } else {
            YearMonth ym = YearMonth.from(date);
            period.put("start", ym.atDay(1).toString());
            period.put("end", ym.atEndOfMonth().toString());
        }

        saveJson(key, period);
        log.debug("Updated {} costs for {}: {}", type, username, delta);
        return true;
    }

    @PostMapping("/merge")
        public ResponseEntity<String> merge(@RequestBody WeeklyMonthlyCostRequest req){
        String type = CostType.parse(req.getType());
        if (type == null) return ResponseEntity.badRequest().body(CostType.INVALID);
        req.setType(type);
        try {
        String user = normalize(req.getUsername());
        mergeCosts(user, req.getType(), req.getCosts());
        // older apps send receipt items sorted by hand here: they count as today's spending too
        Map<String, Double> added = new HashMap<>();
        if (req.getCosts() != null) req.getCosts().forEach((c, v) -> { if (v != null && v > 0) added.put(c, v); });
        if (!added.isEmpty()) {
            updateDatedCosts(user, "weekly", LocalDate.now(), added);
            updateDatedCosts(user, "monthly", LocalDate.now(), added);
        }
        return ResponseEntity.ok("Merged successfully");
        } catch (Exception e){
        org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(ErrorMessages.GENERIC);
        }
    }

    /**
     * Add costs to dated file (for edit flow). This ADDS to existing values, not sets.
     */
    @PostMapping(value = "/add-dated", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> addDatedCosts(@RequestBody Map<String, Object> body) {
        try {
            String username = normalize(String.valueOf(body.get("username")));
            String type = CostType.parse(String.valueOf(body.get("type")));
            if (type == null) return ResponseEntity.badRequest().body(Map.of("error", CostType.INVALID));
            String dateStr = String.valueOf(body.getOrDefault("date", LocalDate.now().toString()));
            @SuppressWarnings("unchecked")
            Map<String, Number> costs = (Map<String, Number>) body.get("costs");

            LocalDate date = LocalDate.parse(dateStr);

            // Convert to double map
            Map<String, Double> delta = new HashMap<>();
            for (var e : costs.entrySet()) {
                double val = e.getValue() == null ? 0.0 : e.getValue().doubleValue();
                if (val > 0) {
                    delta.put(e.getKey(), val);
                }
            }

            // optional: the same entryId is only ever added once (the app retries with it)
            Object entry = body.get("entryId");
            String entryId = entry == null || String.valueOf(entry).isBlank() ? null : String.valueOf(entry);

            // Use updateDatedCosts which ADDS to existing values
            boolean added = updateDatedCosts(username, type, date, delta, entryId);

            return ResponseEntity.ok(Map.of("success", true, "added", added ? delta : Map.of(), "alreadyAdded", !added));
        } catch (Exception e) {
            log.error("addDatedCosts failed", e);
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /**
     * Undo/subtract costs from dated weekly AND monthly costs.
     * Used by receipt undo functionality.
     */
    @PostMapping("/undo-receipt")
    public ResponseEntity<?> undoReceiptCosts(@RequestBody Map<String, Object> body) {
        try {
            String username = normalize(String.valueOf(body.get("username")));
            String dateStr = String.valueOf(body.getOrDefault("date", LocalDate.now().toString()));
            @SuppressWarnings("unchecked")
            Map<String, Number> costs = (Map<String, Number>) body.get("costs");

            LocalDate date = LocalDate.parse(dateStr);

            // Convert to double map with negative values for subtraction
            Map<String, Double> negativeDelta = new HashMap<>();
            for (var e : costs.entrySet()) {
                double val = e.getValue() == null ? 0.0 : e.getValue().doubleValue();
                negativeDelta.put(e.getKey(), -val);
            }

            // Subtract from both weekly and monthly
            subtractDatedCosts(username, "weekly", date, negativeDelta);
            subtractDatedCosts(username, "monthly", date, negativeDelta);

            return ResponseEntity.ok(Map.of("success", true, "message", "Receipt costs undone"));
        } catch (Exception e) {
            log.error("undoReceiptCosts failed", e);
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /**
     * Subtract costs from dated file (for undo). Prevents negative values. Throws if the file can't be
     * read or saved, so the app hears that the undo failed instead of being told it worked.
     */
    private void subtractDatedCosts(String username, String type, LocalDate date, Map<String, Double> negativeDelta) throws Exception {
        String periodKey = "weekly".equalsIgnoreCase(type) ? weekKey(date) : monthKey(date);
        String key = "users/%s/costs/%s/%s.json".formatted(username, CostType.require(type), periodKey);

        Map<String, Object> period = loadJsonOrEmptyIfMissing(key);
        if (period.isEmpty()) return; // Nothing to subtract from

        @SuppressWarnings("unchecked")
        Map<String, Object> days = (Map<String, Object>) period.get("days");
        @SuppressWarnings("unchecked")
        Map<String, Object> totals = (Map<String, Object>) period.get("totals");

        if (days == null || totals == null) return;

        String dayKey = date.toString();
        @SuppressWarnings("unchecked")
        Map<String, Object> dayCosts = (Map<String, Object>) days.getOrDefault(dayKey, new LinkedHashMap<>());

        for (var entry : negativeDelta.entrySet()) {
            String cat = entry.getKey();
            double subtractAmount = Math.abs(entry.getValue());

            double currentDay = 0.0;
            Object dayVal = dayCosts.get(cat);
            if (dayVal instanceof Number) {
                currentDay = ((Number) dayVal).doubleValue();
            }
            double newDay = Math.max(0, round2(currentDay - subtractAmount));
            if (newDay == 0) {
                dayCosts.remove(cat);
            } else {
                dayCosts.put(cat, newDay);
            }
        }
        days.put(dayKey, dayCosts);

        // Recalculate totals from ALL day entries
        totals.clear();
        for (var dayEntry : days.values()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> dc = (Map<String, Object>) dayEntry;
            for (var ce : dc.entrySet()) {
                if (ce.getValue() instanceof Number) {
                    double val = ((Number) ce.getValue()).doubleValue();
                    double cur = 0.0;
                    Object existing = totals.get(ce.getKey());
                    if (existing instanceof Number) cur = ((Number) existing).doubleValue();
                    totals.put(ce.getKey(), round2(cur + val));
                }
            }
        }

        saveJson(key, period);
        log.debug("Subtracted {} costs for {}: {}", type, username, negativeDelta);
    }

    // Calander format for weekly costs
    private static String weekKey(LocalDate date) {
        // Sunday-based week example
        DayOfWeek dow = date.getDayOfWeek();
        LocalDate start = date.minusDays((dow.getValue() % 7)); // Sunday = 0
        int weekOfYear = start.get(WeekFields.SUNDAY_START.weekOfWeekBasedYear());
        int year = start.get(WeekFields.SUNDAY_START.weekBasedYear());
        return "%04d-W%02d".formatted(year, weekOfYear);
    }

    private static String monthKey(LocalDate date) {
        return "%04d-%02d".formatted(date.getYear(), date.getMonthValue());
    }

    // ---------- GET for WEEKLY ----------
    @GetMapping("/weekly/{username}")
    public ResponseEntity<?> getWeeklyPeriod(
            @PathVariable String username,
            @RequestParam(name="week_start") String weekStart // YYYY-MM-DD (Sunday of that week)
    ) {
        try {
            String normUser = normalize(username);
            LocalDate start = LocalDate.parse(weekStart);
            // normalize to the server’s concept of week, then build the key
            WeekFields wf = WeekFields.SUNDAY_START;
            String keyPart = weekKey(start);
            String s3Key = "users/%s/costs/weekly/%s.json".formatted(normUser, keyPart);

            Map<String,Object> period = loadJsonOrEmpty(s3Key);
            // If empty, seed a minimal object so the client can render
            period.putIfAbsent("periodKey", keyPart);
            period.putIfAbsent("start", start.toString());
            period.putIfAbsent("end", start.plusDays(6).toString());
            period.putIfAbsent("days", new LinkedHashMap<String, Map<String, Double>>());
            period.putIfAbsent("totals", new LinkedHashMap<String, Double>());

            return ResponseEntity.ok(period);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(500).body(ErrorMessages.GENERIC);
        }
    }

    // ---------- GET for MONTHLY (optional but handy) ----------
    @GetMapping("/monthly/{username}")
    public ResponseEntity<?> getMonthlyPeriod(
            @PathVariable String username,
            @RequestParam(name="month") String month // "YYYY-MM"
    ) {
        try {
            String normUser = normalize(username);
            YearMonth ym = YearMonth.parse(month);
            String keyPart = String.format("%04d-%02d", ym.getYear(), ym.getMonthValue());
            String s3Key = "users/%s/costs/monthly/%s.json".formatted(normUser, keyPart);

            Map<String,Object> period = loadJsonOrEmpty(s3Key);
            period.putIfAbsent("periodKey", keyPart);
            period.putIfAbsent("start", ym.atDay(1).toString());
            period.putIfAbsent("end", ym.atEndOfMonth().toString());
            period.putIfAbsent("days", new LinkedHashMap<String, Map<String, Double>>());
            period.putIfAbsent("totals", new LinkedHashMap<String, Double>());

            // Include fixed costs so the client can display them
            List<Map<String, Object>> fixedCosts = loadFixedCosts(normUser);
            period.put("fixedCosts", fixedCosts);

            // fixed costs in the totals (budget summary, feedback, charts), each counted once: the fixed
            // amount or what was recorded in that category, whichever is larger (they used to be added).
            // Only once tracking has started: a month before anything was recorded stays empty.
            @SuppressWarnings("unchecked")
            Map<String, Object> totals = (Map<String, Object>) period.get("totals");
            if (countsFixedCosts(ym, hasSpending(totals), () -> firstTrackedMonth(normUser))) {
                com.plotline.backend.service.FixedCosts.countOnceInObjects(totals, fixedCosts);
            }

            return ResponseEntity.ok(period);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(500).body(ErrorMessages.GENERIC);
        }
    }

    @PostMapping(
    value = "/merge-dated",
    consumes = MediaType.APPLICATION_JSON_VALUE,
    produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<?> mergeDatedCosts(@RequestBody Map<String, Object> body) {
        try {
            String username = normalize(String.valueOf(body.get("username")));
            String type = CostType.parse(String.valueOf(body.get("type")));
            if (type == null) return ResponseEntity.badRequest().body(CostType.INVALID);
            String dateStr = String.valueOf(body.getOrDefault("date", LocalDate.now().toString()));
            @SuppressWarnings("unchecked")
            Map<String, Number> costs = (Map<String, Number>) body.get("costs");
            LocalDate date = LocalDate.parse(dateStr);
            boolean replaceAll = Boolean.TRUE.equals(body.get("replaceAll"));

            Map<String, Object> period = setDayCosts(username, type, date, costs, replaceAll);
            // a day typed on Monthly Costs is that week's spending too (the grocery card's "spent this week")
            if ("monthly".equalsIgnoreCase(type) && !replaceAll) setDayCosts(username, "weekly", date, costs, false);
            return ResponseEntity.ok(period);
        } catch (Exception ex) {
            log.error("mergeDatedCosts failed", ex);
            return ResponseEntity.status(500).body(ErrorMessages.GENERIC);
        }
    }

    /** sets one day's amounts in the weekly or monthly file (0 removes a category) and its totals */
    private Map<String, Object> setDayCosts(String username, String type, LocalDate date, Map<String, Number> costs,
                                            boolean replaceAll) throws Exception {
        {
            String periodKey = "weekly".equalsIgnoreCase(type) ? weekKey(date) : monthKey(date);

            String key = "users/%s/costs/%s/%s.json".formatted(username, CostType.require(type), periodKey);
            Map<String, Object> period = loadJsonOrEmptyIfMissing(key); // a failed read mustn't save over the month

            // init fields if new
            period.putIfAbsent("periodKey", periodKey);
            period.putIfAbsent("days", new LinkedHashMap<String, Object>());
            period.putIfAbsent("totals", new LinkedHashMap<String, Object>());

            @SuppressWarnings("unchecked")
            Map<String, Object> days = (Map<String, Object>) period.get("days");
            @SuppressWarnings("unchecked")
            Map<String, Object> totals = (Map<String, Object>) period.get("totals");

            // If replaceAll, clear all existing day entries so the new values become the totals
            if (replaceAll) {
                days.clear();
            }

            String dayKey = date.toString();
            @SuppressWarnings("unchecked")
            Map<String, Object> dayCosts = (Map<String, Object>) days.getOrDefault(dayKey, new LinkedHashMap<>());

            // Set day values (simple overwrite, no delta tracking)
            for (var e : costs.entrySet()) {
                String cat = e.getKey();
                double incoming = e.getValue() == null ? 0.0 : round2(e.getValue().doubleValue());
                if (incoming == 0.0) {
                    dayCosts.remove(cat);
                } else {
                    dayCosts.put(cat, incoming);
                }
            }
            days.put(dayKey, dayCosts);

            // Recalculate totals from ALL day entries + adjustments
            Map<String, Object> newTotals = new LinkedHashMap<>();
            for (var dayEntry : days.values()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> dc = (Map<String, Object>) dayEntry;
                for (var ce : dc.entrySet()) {
                    if (ce.getValue() instanceof Number) {
                        double val = ((Number) ce.getValue()).doubleValue();
                        double cur = 0.0;
                        Object existing = newTotals.get(ce.getKey());
                        if (existing instanceof Number) cur = ((Number) existing).doubleValue();
                        newTotals.put(ce.getKey(), round2(cur + val));
                    }
                }
            }
            // Include monthly adjustments (costs not tied to specific days)
            @SuppressWarnings("unchecked")
            Map<String, Object> adj = (Map<String, Object>) period.getOrDefault("adjustments", new LinkedHashMap<>());
            for (var ae : adj.entrySet()) {
                if (ae.getValue() instanceof Number) {
                    double val = ((Number) ae.getValue()).doubleValue();
                    double cur = 0.0;
                    Object existing = newTotals.get(ae.getKey());
                    if (existing instanceof Number) cur = ((Number) existing).doubleValue();
                    newTotals.put(ae.getKey(), round2(cur + val));
                }
            }
            period.put("totals", newTotals);

            // Store start/end for weekly/monthly
            if ("weekly".equalsIgnoreCase(type)) {
                // compute Sunday-start week
                LocalDate start = date.minusDays((date.getDayOfWeek().getValue() % 7));
                LocalDate end = start.plusDays(6);
                period.put("start", start.toString());
                period.put("end", end.toString());
            } else {
                YearMonth ym = YearMonth.from(date);
                period.put("start", ym.atDay(1).toString());
                period.put("end", ym.atEndOfMonth().toString());
            }

            saveJson(key, period);
            return period;
        }
    }

    /**
     * The monthly trophies for one finished month, checked once (users/<u>/trophy-months.json):
     * Monthly Budgeter when spending (fixed costs counted once) was at or under the budget, Budget
     * Pacer at least 5% under, Healthy Eater when eating out went down and groceries didn't. A month
     * with nothing tracked isn't checked.
     */
    void awardMonthTrophies(String normUser, YearMonth month, List<Map<String, Object>> fixedCosts) throws Exception {
        String key = "%04d-%02d".formatted(month.getYear(), month.getMonthValue());
        String doneKey = "users/%s/trophy-months.json".formatted(normUser);
        List<String> done = new ArrayList<>();
        try {
            byte[] data = s3Service.downloadFile(doneKey);
            if (data != null && data.length > 0) done = new ArrayList<>(new ObjectMapper().readValue(data, new TypeReference<List<String>>() {}));
        } catch (Exception ignored) { /* none yet */ }
        if (done.contains(key)) return;

        Map<String, Double> spent = readMonthlyTotalsOrEmpty(normUser, key);
        if (spent.isEmpty()) return; // nothing tracked: nothing to judge (checked again if it's filled in later)
        com.plotline.backend.service.FixedCosts.countOnce(spent, fixedCosts);
        double budget = monthlyBudgetTotal(normUser);
        double total = spent.entrySet().stream().filter(e -> !isTrackerExcluded(e.getKey())).mapToDouble(Map.Entry::getValue).sum();
        if (budget > 0 && total <= budget) {
            userProfileService.incrementTrophy(normUser, "monthly-budget-met", 1);
            if (total <= budget * 0.95) userProfileService.incrementTrophy(normUser, "budget-pacer", 1);
        }
        YearMonth before = month.minusMonths(1);
        Map<String, Double> previous = readMonthlyTotalsOrEmpty(normUser, "%04d-%02d".formatted(before.getYear(), before.getMonthValue()));
        double eatNow = sumWhere(spent, "eat"), eatBefore = sumWhere(previous, "eat");
        double grocNow = sumWhere(spent, "groc"), grocBefore = sumWhere(previous, "groc");
        if (!previous.isEmpty() && eatBefore > 0 && eatNow < eatBefore && grocNow >= grocBefore) {
            userProfileService.incrementTrophy(normUser, "healthy-eater", 1);
        }
        done.add(key);
        byte[] json = new ObjectMapper().writeValueAsBytes(done);
        s3Service.uploadFile(doneKey, new ByteArrayInputStream(json), json.length);
    }

    private static double sumWhere(Map<String, Double> totals, String part) {
        return totals.entrySet().stream().filter(e -> e.getKey().toLowerCase().contains(part)).mapToDouble(Map.Entry::getValue).sum();
    }

    /** a saving or investing line the Costs tab leaves out of "Spent" (the 401(k), taken from pay, isn't tracked at all) */
    private static boolean isSavedLine(String category) {
        return com.plotline.backend.plan.BudgetLines.isSaving(category) && !isTrackerExcluded(category);
    }

    /** a month's totals as spending: savings, investing and the 401(k) left out, like the Costs tab's "Spent" */
    static void spendingOnly(Map<String, Double> totals) {
        totals.keySet().removeIf(c -> com.plotline.backend.plan.BudgetLines.isSaving(c) || isTrackerExcluded(c));
    }

    private static boolean isTrackerExcluded(String category) {
        String c = category.toLowerCase().replace("(", "").replace(")", "");
        return c.equals("401k") || c.equals("401k contribution");
    }

    /** the monthly budget's total (the current one, else the quiz's), without the 401(k) line */
    private double monthlyBudgetTotal(String normUser) {
        for (String file : List.of("monthly-budget-edited.json", "monthly-budget.json")) {
            try {
                Map<String, Object> saved = loadJsonOrEmpty("users/%s/%s".formatted(normUser, file));
                Object lines = saved.containsKey("budget") ? saved.get("budget") : saved;
                if (lines instanceof Map<?, ?> m && !m.isEmpty()) {
                    double total = 0;
                    for (var e : m.entrySet()) {
                        if (e.getValue() instanceof Number n && !isTrackerExcluded(String.valueOf(e.getKey()))) total += n.doubleValue();
                    }
                    if (total > 0) return total;
                }
            } catch (Exception ignored) { /* try the next */ }
        }
        return 0;
    }

    private Map<String, Object> loadJsonOrEmpty(String key) throws Exception {
        try {
            byte[] raw = s3Service.downloadFile(key);
            return new ObjectMapper().readValue(raw, new TypeReference<Map<String,Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    /** like loadJsonOrEmpty, but only a file that isn't there yet counts as empty: any other failure throws */
    private Map<String, Object> loadJsonOrEmptyIfMissing(String key) throws Exception {
        byte[] raw;
        try {
            raw = s3Service.downloadFile(key);
        } catch (RuntimeException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof software.amazon.awssdk.services.s3.model.NoSuchKeyException) return new LinkedHashMap<>();
            }
            throw e;
        }
        return new ObjectMapper().readValue(raw, new TypeReference<Map<String,Object>>() {});
    }

    private void saveJson(String key, Map<String, Object> payload) throws Exception {
        String json = new ObjectMapper().writeValueAsString(payload);
        try (var in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))) {
            s3Service.uploadFile(key, in, json.length());
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // Feedback
    static record CatDelta(
        String category,
        double current,
        double previous,
        double delta,      // current - previous
        Double pct         // null if previous==0
    ) {}

    static record MonthlyFeedback(
        String month,              // "YYYY-MM"
        String previousMonth,      // most recent compared month "YYYY-MM"
        double totalCurrent,
        double totalPrevious,      // average across up to 6 prior months
        double totalDelta,         // current - average
        java.util.List<CatDelta> deltas,
        boolean overBudget,
        Double monthlyBudget,
        java.util.List<CatDelta> cutbacks,
        int monthsCompared,        // how many prior months were averaged
        String compare,            // "last", "3" or "6"
        java.util.List<MonthTotal> history, // the 6 months up to this one, oldest first
        Double savedCurrent,       // this month's savings and investing, not in the totals; null when none
        Integer soFarDay,          // a month still going: the day it's up to (the compared months cut at the same day); else null
        java.util.List<CatDelta> soFarDeltas // with soFarDay: this month vs the same days of the compared months
    ) {}

    static record MonthTotal(String month, double total, boolean tracked) {}

    /** Helper: parse "YYYY-MM" and return previous month as "YYYY-MM" */
    private static String prevMonthKey(String month) {
        YearMonth ym = YearMonth.parse(month);
        YearMonth pm = ym.minusMonths(1);
        return String.format("%04d-%02d", pm.getYear(), pm.getMonthValue());
    }

    /** Helper: sum the "totals" map from a monthly period file (if missing, returns empty map). */
    @SuppressWarnings("unchecked")
    private Map<String, Double> readMonthlyTotalsOrEmpty(String username, String monthKey) throws Exception {
        String s3Key = "users/%s/costs/monthly/%s.json".formatted(normalize(username), monthKey);
        Map<String,Object> period = loadJsonOrEmpty(s3Key);
        Object totalsObj = period.get("totals");
        if (totalsObj instanceof Map<?,?> raw) {
            Map<String, Double> out = new LinkedHashMap<>();
            for (var e : raw.entrySet()) {
                String k = String.valueOf(e.getKey());
                Object v = e.getValue();
                if (v instanceof Number n) out.put(k, round2(n.doubleValue()));
            }
            return out;
        }
        return new LinkedHashMap<>();
    }

    /**
     * This month's spending against the same first {@code day} days of each compared month, averaged by
     * category. Fixed costs count in full (as they do this month); amounts not tied to a day count too.
     */
    List<CatDelta> soFarDeltas(String normUser, Map<String, Double> current, List<String> priorKeys, int day,
                               List<Map<String, Object>> fixedCosts) {
        Map<String, Double> sum = new LinkedHashMap<>();
        for (String key : priorKeys) {
            Map<String, Double> through = monthThroughDay(normUser, key, day);
            com.plotline.backend.service.FixedCosts.countOnce(through, fixedCosts);
            spendingOnly(through);
            through.forEach((c, v) -> sum.merge(c, v, Double::sum));
        }
        java.util.Set<String> cats = new java.util.TreeSet<>(current.keySet());
        cats.addAll(sum.keySet());
        List<CatDelta> out = new ArrayList<>();
        for (String c : cats) {
            double cur = round2(current.getOrDefault(c, 0.0));
            double pre = round2(sum.getOrDefault(c, 0.0) / priorKeys.size());
            double d = round2(cur - pre);
            out.add(new CatDelta(c, cur, pre, d, pre == 0.0 ? null : round2(d / pre)));
        }
        return out;
    }

    /** a month's recorded amounts from its first {@code day} days, plus amounts not tied to a day */
    @SuppressWarnings("unchecked")
    Map<String, Double> monthThroughDay(String normUser, String monthKey, int day) {
        Map<String, Double> out = new LinkedHashMap<>();
        Map<String, Object> period;
        try {
            period = loadJsonOrEmpty("users/%s/costs/monthly/%s.json".formatted(normUser, monthKey));
        } catch (Exception e) {
            return out;
        }
        if (period.get("days") instanceof Map<?, ?> days) {
            for (var d : days.entrySet()) {
                LocalDate date;
                try { date = LocalDate.parse(String.valueOf(d.getKey())); } catch (Exception e) { continue; }
                if (date.getDayOfMonth() > day || !(d.getValue() instanceof Map<?, ?> costs)) continue;
                for (var c : costs.entrySet()) {
                    if (c.getValue() instanceof Number n) out.merge(String.valueOf(c.getKey()), n.doubleValue(), Double::sum);
                }
            }
        }
        if (period.get("adjustments") instanceof Map<?, ?> adj) {
            for (var c : adj.entrySet()) {
                if (c.getValue() instanceof Number n) out.merge(String.valueOf(c.getKey()), n.doubleValue(), Double::sum);
            }
        }
        out.replaceAll((c, v) -> round2(v));
        out.values().removeIf(v -> v == 0);
        return out;
    }

    /** something was recorded (typed, scanned or synced from a bank) in these totals */
    static boolean hasSpending(Map<String, ?> totals) {
        if (totals == null) return false;
        for (Object v : totals.values()) {
            if (v instanceof Number n && n.doubleValue() != 0) return true;
        }
        return false;
    }

    /**
     * Whether a month's totals include the fixed costs: from the month tracking started (the first month
     * with anything recorded, which can be before the budget was made when a bank's history is synced)
     * onward, and always this month. A month before tracking started shows nothing, not just the bills.
     */
    static boolean countsFixedCosts(YearMonth month, boolean hasSpending, java.util.function.Supplier<YearMonth> firstTracked) {
        if (hasSpending || !month.isBefore(YearMonth.now())) return true;
        YearMonth first = firstTracked.get();
        return first != null && !month.isBefore(first);
    }

    /** the first month with anything recorded, or null when nothing has been */
    YearMonth firstTrackedMonth(String normUser) {
        String prefix = "users/%s/costs/monthly/".formatted(normUser);
        List<String> months = new ArrayList<>();
        try {
            for (String key : s3Service.listKeys(prefix)) {
                String name = key.substring(prefix.length());
                if (name.matches("\\d{4}-\\d{2}\\.json")) months.add(name.substring(0, 7));
            }
        } catch (Exception e) {
            log.warn("Couldn't list {}'s tracked months", normUser, e);
            return null;
        }
        java.util.Collections.sort(months);
        for (String m : months) {
            try {
                if (hasSpending(readMonthlyTotalsOrEmpty(normUser, m))) return YearMonth.parse(m);
            } catch (Exception ignored) { /* an unreadable month doesn't start tracking */ }
        }
        return null;
    }

    /** GET /api/costs/feedback/{username}?month=YYYY-MM  */
    @GetMapping("/feedback/{username}")
    public ResponseEntity<?> getMonthlyFeedback(
            @PathVariable String username,
            @RequestParam(name = "month") String month, // "YYYY-MM"
            // what this month is compared with: "last" month, the "3"- or "6"-month average (of tracked months)
            @RequestParam(name = "compare", defaultValue = "6") String compare,
            // the user's day of the month, when it's the month they're in (the server's clock can be a day off)
            @RequestParam(name = "day", required = false) Integer day
    ) {
        try {
            String normUser = normalize(username);

            // Load fixed costs once
            List<Map<String, Object>> fixedCosts = loadFixedCosts(normUser);

            // this month, with fixed costs counted once
            Map<String, Double> curTotals = readMonthlyTotalsOrEmpty(normUser, month);
            com.plotline.backend.service.FixedCosts.countOnce(curTotals, fixedCosts);
            // savings and investing aren't spending (as on the Costs tab): shown on their own line
            double savedCurrent = round2(curTotals.entrySet().stream()
                    .filter(e -> isSavedLine(e.getKey())).mapToDouble(Map.Entry::getValue).sum());
            spendingOnly(curTotals);

            // the compared months: the most recent tracked ones (up to a year back), as many as asked for
            int wanted = switch (compare) { case "last" -> 1; case "3" -> 3; default -> 6; };
            YearMonth ym = YearMonth.parse(month);
            java.util.List<Map<String, Double>> priorMonths = new java.util.ArrayList<>();
            java.util.List<String> priorKeys = new java.util.ArrayList<>();
            String mostRecentPrevKey = null;

            for (int i = 1; i <= 12 && priorMonths.size() < wanted; i++) {
                YearMonth prevYM = ym.minusMonths(i);
                String prevKey = String.format("%04d-%02d", prevYM.getYear(), prevYM.getMonthValue());
                Map<String, Double> rawPrev = readMonthlyTotalsOrEmpty(normUser, prevKey);
                if (rawPrev.isEmpty()) continue; // no tracked data for this month

                Map<String, Double> enriched = new LinkedHashMap<>(rawPrev);
                com.plotline.backend.service.FixedCosts.countOnce(enriched, fixedCosts);
                spendingOnly(enriched);

                if (mostRecentPrevKey == null) mostRecentPrevKey = prevKey;
                priorMonths.add(enriched);
                priorKeys.add(prevKey);
            }

            // spending each month for the trend chart: this month and the 5 before (fixed costs counted once)
            // (a month counts from when tracking started, the same rule as the Budget tab's monthly chart)
            java.util.List<MonthTotal> history = new java.util.ArrayList<>();
            YearMonth[] firstTracked = new YearMonth[1];
            boolean[] firstLooked = new boolean[1];
            java.util.function.Supplier<YearMonth> first = () -> {
                if (!firstLooked[0]) { firstTracked[0] = firstTrackedMonth(normUser); firstLooked[0] = true; }
                return firstTracked[0];
            };
            for (int i = 5; i >= 0; i--) {
                YearMonth hm = ym.minusMonths(i);
                String hk = String.format("%04d-%02d", hm.getYear(), hm.getMonthValue());
                Map<String, Double> raw = i == 0 ? readMonthlyTotalsOrEmpty(normUser, month) : readMonthlyTotalsOrEmpty(normUser, hk);
                boolean tracked = countsFixedCosts(hm, hasSpending(raw), first);
                if (tracked) com.plotline.backend.service.FixedCosts.countOnce(raw, fixedCosts);
                spendingOnly(raw);
                history.add(new MonthTotal(hk, round2(raw.values().stream().mapToDouble(Double::doubleValue).sum()), tracked));
            }

            int monthsCompared = priorMonths.size();

            // a month still going is compared with the same days of the earlier months (Dec 1-7 vs Nov 1-7)
            int today = day != null ? day : ym.equals(YearMonth.now()) ? LocalDate.now().getDayOfMonth() : ym.lengthOfMonth();
            Integer soFarDay = (day != null || ym.equals(YearMonth.now())) && today >= 1 && today < ym.lengthOfMonth()
                    && monthsCompared > 0 ? today : null;

            // Build per-category averages across all N prior months (missing months count as $0)
            Map<String, Double> avgPrevTotals = new LinkedHashMap<>();
            if (monthsCompared > 0) {
                java.util.Set<String> allPrevCats = new java.util.LinkedHashSet<>();
                for (var m : priorMonths) allPrevCats.addAll(m.keySet());
                for (String cat : allPrevCats) {
                    double sum = 0.0;
                    for (var m : priorMonths) sum += m.getOrDefault(cat, 0.0);
                    avgPrevTotals.put(cat, round2(sum / monthsCompared));
                }
            }

            // Union of categories
            java.util.Set<String> cats = new java.util.TreeSet<>();
            cats.addAll(curTotals.keySet());
            cats.addAll(avgPrevTotals.keySet());

            java.util.List<CatDelta> deltas = new java.util.ArrayList<>();
            double totalCur = 0.0, totalPrev = 0.0;

            for (String c : cats) {
                double cur = round2(curTotals.getOrDefault(c, 0.0));
                double pre = round2(avgPrevTotals.getOrDefault(c, 0.0));
                double d   = round2(cur - pre);
                Double pct = (pre == 0.0) ? null : round2(d / pre);
                deltas.add(new CatDelta(c, cur, pre, d, pct));
                totalCur  += cur;
                totalPrev += pre;
            }
            totalCur  = round2(totalCur);
            totalPrev = round2(totalPrev);

            double monthlyBudget = totalPrev; // fallback: avg spend as soft budget
            boolean overBudget = totalCur > monthlyBudget && monthlyBudget > 0;

            double overAmount = overBudget ? round2(totalCur - monthlyBudget) : 0.0;
            java.util.List<CatDelta> cutbacks = new java.util.ArrayList<>();
            if (overBudget && overAmount > 0) {
                java.util.List<CatDelta> overs = deltas.stream()
                        .filter(d -> d.delta > 0)
                        .sorted((a, b) -> Double.compare(b.delta, a.delta))
                        .toList();
                double remaining = overAmount;
                for (CatDelta d : overs) {
                    double take = Math.min(d.delta, remaining);
                    cutbacks.add(new CatDelta(d.category, d.current, d.previous, round2(take), d.pct));
                    remaining = round2(remaining - take);
                    if (remaining <= 0) break;
                }
            }

            String prevLabel = mostRecentPrevKey != null ? mostRecentPrevKey : prevMonthKey(month);
            MonthlyFeedback payload = new MonthlyFeedback(
                month,
                prevLabel,
                totalCur,
                totalPrev,
                round2(totalCur - totalPrev),
                deltas,
                overBudget,
                monthlyBudget > 0 ? monthlyBudget : null,
                cutbacks,
                monthsCompared,
                compare,
                history,
                savedCurrent > 0 ? savedCurrent : null,
                soFarDay,
                soFarDay == null ? null : soFarDeltas(normUser, curTotals, priorKeys, soFarDay, fixedCosts)
            );

            // monthly trophies: once per finished month (they used to count every time this page loaded)
            try {
                awardMonthTrophies(normUser, YearMonth.now().minusMonths(1), fixedCosts);
            } catch (Exception ignore) { /* non-fatal */ }

            return ResponseEntity.ok(payload);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }


    // ==================== Transaction Management ====================

    /** GET /api/costs/transactions/{username}?month=YYYY-MM */
    @GetMapping("/transactions/{username}")
    public ResponseEntity<?> getTransactions(
            @PathVariable String username,
            @RequestParam(name = "month") String month) {
        try {
            String normUser = normalize(username);
            List<Map<String, Object>> txns = costsService.getTransactions(normUser, month);
            return ResponseEntity.ok(txns);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /** PUT /api/costs/transactions/{username}/{txnId}?month=YYYY-MM */
    @PutMapping("/transactions/{username}/{txnId}")
    public ResponseEntity<?> editTransaction(
            @PathVariable String username,
            @PathVariable String txnId,
            @RequestParam(name = "month") String month,
            @RequestBody Map<String, Object> body) {
        try {
            String normUser = normalize(username);
            double newAmount = 0.0;
            Object amountObj = body.get("amount");
            if (amountObj instanceof Number) newAmount = ((Number) amountObj).doubleValue();

            Map<String, Object> result = costsService.editTransaction(normUser, month, txnId, newAmount);
            if (result == null) {
                return ResponseEntity.status(404).body(Map.of("error", "Transaction not found"));
            }
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /** PUT /api/costs/transactions/{username}/{txnId}/category?month=YYYY-MM */
    @PutMapping("/transactions/{username}/{txnId}/category")
    public ResponseEntity<?> recategorizeTransaction(
            @PathVariable String username,
            @PathVariable String txnId,
            @RequestParam(name = "month") String month,
            @RequestBody Map<String, Object> body) {
        try {
            String normUser = normalize(username);
            String newCategory = (String) body.get("category");
            if (newCategory == null || newCategory.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "category is required"));
            }
            Map<String, Object> result = costsService.recategorizeTransaction(normUser, month, txnId, newCategory, true);
            if (result == null) {
                return ResponseEntity.status(404).body(Map.of("error", "Transaction not found"));
            }
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /** POST /api/costs/transactions/{username}/{txnId}/revert?month=YYYY-MM */
    @PostMapping("/transactions/{username}/{txnId}/revert")
    public ResponseEntity<?> revertTransaction(
            @PathVariable String username,
            @PathVariable String txnId,
            @RequestParam(name = "month") String month) {
        try {
            String normUser = normalize(username);
            Map<String, Object> result = costsService.revertTransaction(normUser, month, txnId);
            if (result == null) {
                return ResponseEntity.status(404).body(Map.of("error", "Transaction not found"));
            }
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /** DELETE /api/costs/transactions/{username}/{txnId}?month=YYYY-MM */
    @DeleteMapping("/transactions/{username}/{txnId}")
    public ResponseEntity<?> deleteTransaction(
            @PathVariable String username,
            @PathVariable String txnId,
            @RequestParam(name = "month") String month) {
        try {
            String normUser = normalize(username);
            boolean deleted = costsService.deleteTransaction(normUser, month, txnId);
            if (!deleted) {
                return ResponseEntity.status(404).body(Map.of("error", "Transaction not found"));
            }
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    // ==================== Fixed Monthly Costs ====================

    /** GET /api/costs/fixed/{username} — list all fixed monthly costs */
    @GetMapping("/fixed/{username}")
    public ResponseEntity<?> getFixedCosts(@PathVariable String username) {
        try {
            String normUser = normalize(username);
            List<Map<String, Object>> fixed = loadFixedCosts(normUser);
            return ResponseEntity.ok(fixed);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /**
     * POST /api/costs/fixed/{username} — add or update a fixed cost. One they set themselves is theirs
     * from then on: the budget quiz's sync (FixedCosts.applyQuizBudget) no longer resets its amount.
     */
    @PostMapping("/fixed/{username}")
    public ResponseEntity<?> saveFixedCost(
            @PathVariable String username,
            @RequestBody Map<String, Object> body) {
        try {
            String normUser = normalize(username);
            List<Map<String, Object>> fixed = loadFixedCosts(normUser);

            String id = body.get("id") != null ? String.valueOf(body.get("id")) : null;
            String category = (String) body.get("category");
            double amount = body.get("amount") instanceof Number
                    ? ((Number) body.get("amount")).doubleValue() : 0.0;

            if (category == null || category.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "category is required"));
            }
            if (com.plotline.backend.service.FixedCosts.neverFixed(category)) {
                return ResponseEntity.badRequest().body(Map.of("error",
                        "Subscriptions count as they're charged: a linked card records them, or add them on the day."));
            }

            if (id != null && !id.isBlank()) {
                // Update existing by id
                for (var fc : fixed) {
                    if (id.equals(fc.get("id"))) {
                        fc.put("category", category);
                        fc.put("amount", round2(amount));
                        fc.remove("source");
                        break;
                    }
                }
            } else {
                // Check if a fixed cost with the same category already exists — overwrite it
                boolean found = false;
                for (var fc : fixed) {
                    if (category.equalsIgnoreCase(String.valueOf(fc.get("category")))) {
                        fc.put("amount", round2(amount));
                        fc.remove("source");
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("id", java.util.UUID.randomUUID().toString());
                    entry.put("category", category);
                    entry.put("amount", round2(amount));
                    fixed.add(entry);
                }
            }

            saveFixedCosts(normUser, fixed);
            return ResponseEntity.ok(fixed);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    /** DELETE /api/costs/fixed/{username}/{id} — remove a fixed cost */
    @DeleteMapping("/fixed/{username}/{id}")
    public ResponseEntity<?> deleteFixedCost(
            @PathVariable String username,
            @PathVariable String id) {
        try {
            String normUser = normalize(username);
            List<Map<String, Object>> fixed = loadFixedCosts(normUser);
            Map<String, Object> gone = fixed.stream().filter(fc -> id.equals(fc.get("id"))).findFirst().orElse(null);
            if (gone == null) {
                return ResponseEntity.status(404).body(Map.of("error", "Fixed cost not found"));
            }
            fixed.remove(gone);
            // one the quiz added: retaking the quiz doesn't add it back
            if ("quiz".equals(gone.get("source"))) fixedCostsStore.rememberRemoved(normUser, String.valueOf(gone.get("category")));
            saveFixedCosts(normUser, fixed);
            return ResponseEntity.ok(fixed);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of("error", ErrorMessages.forApp(e)));
        }
    }

    private List<Map<String, Object>> loadFixedCosts(String username) {
        return fixedCostsStore.load(username);
    }

    private void saveFixedCosts(String username, List<Map<String, Object>> fixed) throws Exception {
        fixedCostsStore.save(username, fixed);
    }
}
