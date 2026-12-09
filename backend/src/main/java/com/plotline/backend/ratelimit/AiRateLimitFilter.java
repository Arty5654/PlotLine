package com.plotline.backend.ratelimit;

import java.io.IOException;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.plotline.backend.security.CurrentUser;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Caps AI features (each one calls OpenAI, which costs money) at RateLimit.AI_PER_USER per
 * signed-in user. Grocery price estimates have their own cap, RateLimit.GROCERY_ESTIMATES_PER_USER,
 * since the app asks for one every time an item is added. Runs after the login filter, which identifies the user, and the membership
 * check, so locked accounts don't use up their quota.
 */
@Component
@Order(4)
public class AiRateLimitFilter extends OncePerRequestFilter {

    // every endpoint that calls OpenAI (one request counts once, even if it makes several calls)
    static final Set<String> AI_ENDPOINTS = Set.of(
            "/api/llm/budget",
            "/api/llm/budget/regen",
            "/api/llm/portfolio",
            "/api/llm/portfolio/rate",
            "/api/costs/upload-receipt",
            "/api/nutrition/analyze-food",
            "/openai/string-response",
            "/api/groceryLists/generate-from-meal",
            "/api/groceryLists/generate-meal-from-list",
            "/api/groceryLists/generate-list-from-goal",
            "/api/tools/commute-prices",    // AI estimates when a place isn't cached yet
            "/api/afford/ongoing-costs"
    );

    // grocery price estimates: also OpenAI, counted against their own daily cap
    static final Set<String> GROCERY_ESTIMATE_ENDPOINTS = Set.of(
            "/api/groceryLists/estimate-grocery-cost",
            "/api/groceryLists/estimate-grocery-cost-live"
    );

    private final RateLimiter limiter;
    private final boolean enabled;

    public AiRateLimitFilter(RateLimiter limiter, @Value("${plotline.ratelimit.enabled:true}") boolean enabled) {
        this.limiter = limiter;
        this.enabled = enabled;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !enabled || !"POST".equals(request.getMethod())
                || !(AI_ENDPOINTS.contains(path) || GROCERY_ESTIMATE_ENDPOINTS.contains(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String user = CurrentUser.get(request);
        if (user != null) {
            String path = request.getRequestURI().substring(request.getContextPath().length());
            boolean groceryEstimate = GROCERY_ESTIMATE_ENDPOINTS.contains(path);
            RateLimit limit = groceryEstimate ? RateLimit.GROCERY_ESTIMATES_PER_USER : RateLimit.AI_PER_USER;
            RateLimiter.Decision decision = limiter.tryConsume(limit, user);
            if (!decision.allowed()) {
                RateLimitResponses.tooManyRequests(response,
                        "You've reached today's limit for " + (groceryEstimate ? "grocery price estimates" : "AI features")
                                + ". Try again in " + RateLimitResponses.waitTime(decision.retryAfterSeconds()) + ".",
                        decision.retryAfterSeconds());
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
