package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.plotline.backend.dto.Trophy;

class TrophyMessageTest {

    @Test
    @DisplayName("A level trophy's post names the level; a one-time trophy's doesn't (no 'Diamond level of Picture Perfect')")
    void earnedMessage() {
        Trophy levels = new Trophy("meal-prepper", "Meal Prepper", "", 0, 0, new int[]{1, 5, 10, 25}, "");
        assertThat(UserProfileService.earnedMessage(levels, 1)).isEqualTo("Earned the Bronze level of 'Meal Prepper' trophy!");
        assertThat(UserProfileService.earnedMessage(levels, 4)).isEqualTo("Earned the Diamond level of 'Meal Prepper' trophy!");

        Trophy once = new Trophy("first-profile-picture", "Picture Perfect", "", 0, 0, new int[]{0, 0, 0, 1}, "");
        assertThat(UserProfileService.earnedMessage(once, 4)).isEqualTo("Earned the 'Picture Perfect' trophy!");
    }
}
