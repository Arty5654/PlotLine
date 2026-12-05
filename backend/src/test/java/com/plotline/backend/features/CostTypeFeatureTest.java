package com.plotline.backend.features;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.plotline.backend.costs.CostType;

/** The cost type ends up in S3 file names, so only "weekly" and "monthly" get through. */
class CostTypeFeatureTest extends FeatureTestBase {

    @Test
    void onlyWeeklyOrMonthly() throws Exception {
        User me = newUser();
        int before = ((com.plotline.backend.testsupport.InMemoryS3Client) s3).objectCount();

        assertThat(call(postJson(me, "/api/costs", Map.of("username", me.name(), "type", "../budget",
                "costs", Map.of("Food", 5))), 400).asText()).isEqualTo(CostType.INVALID);
        call(postJson(me, "/api/costs/merge", Map.of("username", me.name(), "type", "rent", "costs", Map.of("Food", 5))), 400);
        call(postJson(me, "/api/costs/add-dated", Map.of("username", me.name(), "type", "x",
                "date", "2026-12-01", "costs", Map.of("Food", 5))), 400);
        call(postJson(me, "/api/costs/merge-dated", Map.of("username", me.name(), "type", "daily",
                "date", "2026-12-01", "costs", Map.of("Food", 5))), 400);
        call(getAs(me, "/api/costs/{u}/budget", me.name()), 400);
        call(deleteAs(me, "/api/costs/{u}/account", me.name()), 400);
        assertThat(((com.plotline.backend.testsupport.InMemoryS3Client) s3).objectCount()).isEqualTo(before);

        // the real types still work, in any case
        ok(postJson(me, "/api/costs/merge-dated", Map.of("username", me.name(), "type", "Monthly",
                "date", "2026-12-01", "costs", Map.of("Food", 5))));
        assertThat(ok(getAs(me, "/api/costs/{u}/WEEKLY?date=2026-12-01", me.name())).get("type").asText()).isEqualTo("weekly");
    }
}
