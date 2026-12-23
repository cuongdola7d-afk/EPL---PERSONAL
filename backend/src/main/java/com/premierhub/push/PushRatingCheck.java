package com.premierhub.push;

import com.premierhub.fanrating.FanRatingData.State;
import com.premierhub.fanrating.FanRatingService;
import org.springframework.stereotype.Component;

/** Reads (never changes) whether the match's "Chấm điểm" tab is OPEN. */
@Component
class PushRatingCheck {
    private final FanRatingService fanRatings;

    PushRatingCheck(FanRatingService fanRatings) { this.fanRatings = fanRatings; }

    boolean open(int fixtureId) {
        return fanRatings.state(fixtureId).orElse(State.NOT_OPEN) == State.OPEN;
    }
}
