package com.plotline.backend.controller;

import com.plotline.backend.investing.TickerDirectory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.plotline.backend.service.OpenAIService;
import com.plotline.backend.service.PortfolioService;
import com.plotline.backend.dto.SavedPortfolio;
import com.plotline.backend.dto.SavedPortfolio.AccountType;
import com.plotline.backend.service.S3Service;
import com.plotline.backend.service.UserProfileService;
import com.plotline.backend.investing.InvestingQuiz;
import com.plotline.backend.investing.InvestorFacts;
import static com.plotline.backend.util.UsernameUtils.normalize;

import org.apache.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Iterator;

@RestController
@RequestMapping("/api/llm")
public class PortfolioController {
    private static final Logger log = LoggerFactory.getLogger(PortfolioController.class);


    @Autowired
    private OpenAIService openAIService;

    @Autowired
    private PortfolioService portfolioService;

    @Autowired
    private S3Service s3Service;

    @Autowired
    private UserProfileService userProfileService;

    @Autowired
    private InvestorFacts investorFacts;

    /**
     * What the quiz can fill in and show: income, the account's budget line, the emergency fund,
     * high-interest debts, the other account's holdings, the IRA limits, and last time's answers.
     */
    @GetMapping("/portfolio/quiz/{username}")
    public ResponseEntity<InvestorFacts.Facts> quizFacts(@PathVariable String username,
            @RequestParam(name = "account", defaultValue = "BROKERAGE") AccountType account) {
        return ResponseEntity.ok(investorFacts.load(normalize(username), account));
    }

    @PostMapping("/portfolio")
    public ResponseEntity<String> generatePortfolio(@RequestBody Map<String, String> quizData) {
        try {
            String username = normalize(quizData.get("username"));
            AccountType accountType = AccountType.fromString(quizData.get("account"));

            InvestorFacts.Facts facts = investorFacts.load(username, accountType);
            LocalDate today = LocalDate.now();
            List<String> notes = InvestingQuiz.notes(accountType, quizData, facts, today);
            String response = InvestingQuiz.fixAllocations(
                    openAIService.generateResponsePortfolio(InvestingQuiz.prompt(accountType, quizData, facts, notes, today)),
                    facts.monthlyAmount());

            // a new portfolio for this account replaces its edits (the app saves the new original next)
            portfolioService.deleteEditedPortfolio(username, accountType);
            investorFacts.saveAnswers(username, accountType, quizData);

            // save trophy progress for making portfolio
            userProfileService.incrementTrophy(username, "llm-investor", 1);
            userProfileService.incrementTrophy(username, "investing-streak", 1);

            return ResponseEntity.ok(InvestingQuiz.notesSection(notes) + response);

        } catch (Exception e) {
            log.error("generatePortfolio failed", e);
            return ResponseEntity.status(500).body("Error generating portfolio");
        }
    }

    @PostMapping("/portfolio/save-original")
    public ResponseEntity<String> saveOriginalPortfolio(@RequestBody SavedPortfolio portfolio) {
        try {
            if (portfolio.getAccount() == null) {
                portfolio.setAccount(SavedPortfolio.AccountType.BROKERAGE);
            }
            portfolioService.saveOriginalPortfolio(normalize(portfolio.getUsername()), portfolio.getAccount(), portfolio);
            return ResponseEntity.ok("Original portfolio saved");
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(getClass()).error("Request failed", e);
            return ResponseEntity.status(500).body("Failed to save original portfolio.");
        }
    }



    @PostMapping("/portfolio/save")
    public ResponseEntity<String> saveEditedPortfolio(@RequestBody SavedPortfolio newPortfolio) {
        try {
            if (newPortfolio.getAccount() == null) {
                newPortfolio.setAccount(SavedPortfolio.AccountType.BROKERAGE);
            }
            portfolioService.saveEditedPortfolio(normalize(newPortfolio.getUsername()), newPortfolio.getAccount(), newPortfolio);
            return ResponseEntity.ok("Edited portfolio saved.");
        } catch (Exception e) {
            log.error("saveEditedPortfolio failed", e);
            return ResponseEntity.status(500).body("Failed to save edited portfolio.");
        }
    }

    /**
     * The edited portfolio, else the original. A quiz portfolio's dollar amounts are worked out again from its
     * percentages and today's budget line, so one saved before a budget change (or before the amounts were
     * fixed on the server) never shows a different monthly total from the budget. Edited ones keep the amount
     * the person typed.
     */
    @GetMapping("/portfolio/{username}")
    public ResponseEntity<SavedPortfolio> getPortfolio(@PathVariable String username, @RequestParam(name="account", defaultValue="BROKERAGE") AccountType account) {
        String normUser = normalize(username);
        SavedPortfolio portfolio = portfolioService.loadEditedPortfolio(normUser, account);
        if (portfolio == null) portfolio = portfolioService.loadOriginalPortfolio(normUser, account);
        if (portfolio == null) return ResponseEntity.notFound().build();
        try {
            portfolio.setPortfolio(InvestingQuiz.fixAllocations(portfolio.getPortfolio(),
                    investorFacts.monthlyAmount(normUser, account)));
        } catch (Exception e) {
            log.warn("Couldn't update the portfolio's amounts from the budget", e); // still show it as saved
        }
        return ResponseEntity.ok(portfolio);
    }

    @PostMapping("/portfolio/revert/{username}")
    public ResponseEntity<String> revertToOriginal(@PathVariable String username, @RequestParam(name = "account", defaultValue = "BROKERAGE") AccountType account) {
        String normUser = normalize(username);
        SavedPortfolio original = portfolioService.loadOriginalPortfolio(normUser, account);
        if (original == null) {
            return ResponseEntity.status(404).body("Original portfolio not found");
        }
        portfolioService.saveEditedPortfolio(normUser, account, original);
        // Clean up old edited portfolio
        portfolioService.deleteEditedPortfolio(normUser, account);
        return ResponseEntity.ok("Reverted to original portfolio");
    }

    // real tickers (optional: web-layer tests have none)
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private TickerDirectory tickers;

    /** "We couldn't find XYZQ…": the app shows this instead of a rating */
    static ResponseEntity<Map<String, Object>> unknownTickers(List<String> unknown) {
        String message = unknown.size() == 1
            ? "We couldn't find the ticker " + unknown.get(0) + ". Check the spelling and try again."
            : "We couldn't find these tickers: " + String.join(", ", unknown) + ". Check the spelling and try again.";
        return ResponseEntity.badRequest().body(Map.of("error", message, "unknownTickers", unknown));
    }

    @PostMapping("/portfolio/rate")
    public ResponseEntity<?> ratePortfolio(@RequestBody Map<String, String> body) {
        try {
            String portfolioText = body.get("portfolio");
            String accountType = body.getOrDefault("accountType", "BROKERAGE");

            if (portfolioText == null || portfolioText.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Portfolio text is required"));
            }

            // a ticker that doesn't exist: say so instead of rating it (and before using an AI rating)
            var check = tickers != null ? tickers.check(TickerDirectory.holdings(portfolioText)) : null;
            if (check != null && !check.unknown().isEmpty()) return unknownTickers(check.unknown());

            // the same holdings got B+ one day and B- the next: a rating is kept, so asking again gives the same one
            String user = signedInUser();
            String savedKey = user != null ? ratingKey(user, accountType, portfolioText) : null;
            ObjectMapper mapper = new ObjectMapper();
            JsonNode saved = savedKey != null ? loadRating(savedKey, mapper) : null;
            if (saved != null) return ResponseEntity.ok(saved);

            List<String> funds = check != null ? check.funds() : List.of();
            String rating = openAIService.ratePortfolio(portfolioText, accountType, funds);
            // Parse into JsonNode so the response is always raw JSON, not a quoted string
            JsonNode ratingNode = mapper.readTree(rating);
            // mutual funds aren't in the directory: the AI says which aren't real (only those it was asked about count)
            List<String> fakeFunds = new java.util.ArrayList<>();
            for (JsonNode t : ratingNode.path("unknownTickers")) {
                String ticker = t.asText().trim().toUpperCase();
                if (funds.contains(ticker)) fakeFunds.add(ticker);
            }
            if (!fakeFunds.isEmpty()) return unknownTickers(fakeFunds);
            // the letter comes from the score, so a 7.0 is always the same grade
            double score = ratingNode.path("overallScore").asDouble(Double.NaN);
            if (ratingNode instanceof com.fasterxml.jackson.databind.node.ObjectNode obj && !Double.isNaN(score)) {
                obj.put("letter", com.plotline.backend.investing.PortfolioGrade.letter(score));
                // only a real rating is kept (not an error, not a refusal)
                if (savedKey != null && !ratingNode.has("error")) saveRating(savedKey, obj, mapper);
            }
            return ResponseEntity.ok(ratingNode);
        } catch (Exception e) {
            log.error("ratePortfolio failed", e);
            return ResponseEntity.status(500).body(Map.of("error", "Error rating portfolio"));
        }
    }

    /** bump to rate every portfolio afresh (a new prompt or model) */
    static final String RATING_VERSION = "v1";

    /**
     * Where a rating is kept: under the person's folder (deleted with the account), one per account and
     * holdings. Spacing and letter case don't count, so the same holdings always find the same rating;
     * any change to them (a ticker or a percentage) gets a new one.
     */
    static String ratingKey(String user, String accountType, String portfolioText) {
        String holdings = portfolioText.strip().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
        String account = accountType == null ? "BROKERAGE" : accountType.strip().toUpperCase(java.util.Locale.ROOT);
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest((RATING_VERSION + "|" + account + "|" + holdings).getBytes(StandardCharsets.UTF_8));
            return "users/" + user + "/portfolio-ratings/" + java.util.HexFormat.of().formatHex(hash) + ".json";
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String signedInUser() {
        try {
            return com.plotline.backend.security.CurrentUser.require();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private JsonNode loadRating(String key, ObjectMapper mapper) {
        try {
            byte[] data = s3Service.downloadFile(key);
            JsonNode node = data != null ? mapper.readTree(data) : null;
            return node != null && node.has("overallScore") ? node : null;
        } catch (Exception e) {
            return null;   // none yet
        }
    }

    private void saveRating(String key, JsonNode rating, ObjectMapper mapper) {
        try {
            byte[] bytes = mapper.writeValueAsBytes(rating);
            s3Service.uploadFile(key, new ByteArrayInputStream(bytes), bytes.length);
        } catch (Exception e) {
            log.warn("Couldn't keep the portfolio rating: {}", e.getMessage());   // the rating is still shown
        }
    }

    // For Stock News
    @GetMapping("/portfolio/risk/{username}")
    public ResponseEntity<String> getRiskTolerance(@PathVariable String username, @RequestParam(name = "account", defaultValue = "BROKERAGE") AccountType account) {
        String normUser = normalize(username);
        // Try to load the edited portfolio first
        SavedPortfolio portfolio = portfolioService.loadEditedPortfolio(normUser, account);
    
        // If no edited portfolio or risk is invalid, try to load the original
        if (portfolio == null || portfolio.getRiskTolerance() == null || portfolio.getRiskTolerance().equalsIgnoreCase("Edited")) {
            portfolio = portfolioService.loadOriginalPortfolio(normUser, account);
    
            // If still null or invalid, return default
            if (portfolio == null || portfolio.getRiskTolerance() == null) {
                return ResponseEntity.ok("Medium");
            }
        }
    
        log.debug("RISK FOR NEWS: {}", portfolio.getRiskTolerance());
        return ResponseEntity.ok(portfolio.getRiskTolerance());
    }
    

}
