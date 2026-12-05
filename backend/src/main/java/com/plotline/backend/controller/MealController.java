package com.plotline.backend.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.plotline.backend.service.MealService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/meals")
public class MealController {
    private static final Logger log = LoggerFactory.getLogger(MealController.class);


    @Autowired
    private MealService mealService;

    // Endpoint to get all meals for a user
    @GetMapping("/{username}/all")
    public List<Map<String, Object>> getAllMeals(@PathVariable String username) {
        try {
            // Fetch all meals data for the user from S3
            return mealService.getAllMealsFromS3(username);
        } catch (IOException e) {
            log.error("getAllMeals failed", e);
            return List.of(Map.of("error", com.plotline.backend.util.ErrorMessages.GENERIC));
        }
    }

    // Endpoint to get a specific meal by its mealID and username
    @GetMapping("/{username}/meals/{mealID}")
    public ResponseEntity<Map<String, Object>> getMealDetails(@PathVariable String username, @PathVariable String mealID) {
        try {
            Map<String, Object> meal = mealService.getMealFromS3(username, mealID);
            return ResponseEntity.ok(meal);
        } catch (IOException e) {
            log.error("getMealDetails failed", e);
            return ResponseEntity.status(500).body(Map.of("error", com.plotline.backend.util.ErrorMessages.GENERIC));
        }
    }

    // Endpoint to delete a specific meal
    @DeleteMapping("/{username}/{mealID}")
    public ResponseEntity<String> deleteMeal(@PathVariable String username, @PathVariable String mealID) {
        try {
            mealService.deleteMeal(username, mealID);
            return ResponseEntity.ok("Meal deleted successfully.");
        } catch (Exception e) {
            log.error("deleteMeal failed", e);
            return ResponseEntity.status(500).body(com.plotline.backend.util.ErrorMessages.GENERIC);
        }
    }
}
