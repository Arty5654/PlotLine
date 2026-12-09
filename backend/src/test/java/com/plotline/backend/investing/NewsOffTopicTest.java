package com.plotline.backend.investing;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** A crypto story under a broad fund theme is left out (a stablecoin story showed under Bonds · BND). */
class NewsOffTopicTest {

    @Test
    void cryptoHeadlineUnderBondsIsLeftOut() {
        assertTrue(NewsTopics.offTopic(NewsTopics.BONDS, "Stablecoin issuers now hold more Treasuries than most countries"));
        assertTrue(NewsTopics.offTopic(NewsTopics.US_MARKET, "Bitcoin jumps as US stocks rally"));
        assertTrue(NewsTopics.offTopic(NewsTopics.RATES, "Crypto markets brace for the Fed"));
    }

    @Test
    void ordinaryHeadlinesStay() {
        assertFalse(NewsTopics.offTopic(NewsTopics.BONDS, "Treasury yields climb after jobs report"));
        assertFalse(NewsTopics.offTopic(NewsTopics.RATES, "Whether the Fed cuts again is up in the air"));
        assertFalse(NewsTopics.offTopic(NewsTopics.BONDS, null));
    }

    @Test
    void cryptoThemesKeepCryptoStories() {
        assertFalse(NewsTopics.offTopic(NewsTopics.CRYPTO, "Bitcoin tops $100,000"));
        assertFalse(NewsTopics.offTopic(NewsTopics.SEMIS, "Chip makers ride the blockchain boom"));
    }
}
