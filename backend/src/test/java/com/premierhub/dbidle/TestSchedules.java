package com.premierhub.dbidle;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/** Match-window gates for tests in other packages, filled without a database. */
public final class TestSchedules {
    private TestSchedules() { }

    /** An enabled gate that already holds these fixtures (an empty list = loaded, no matches). */
    public static MatchWindowSchedule withFixtures(Clock clock, MatchWindowSchedule.Fixture... fixtures) {
        MatchWindowSchedule schedule = new MatchWindowSchedule(null, clock, true);
        schedule.useFixtures(List.of(fixtures));
        return schedule;
    }

    public static MatchWindowSchedule.Fixture scheduled(int id, Instant kickoff) {
        return new MatchWindowSchedule.Fixture(id, 18, kickoff, "TIMED", "TIMED");
    }

    public static MatchWindowSchedule.Fixture finished(int id, Instant kickoff) {
        return new MatchWindowSchedule.Fixture(id, 18, kickoff, "FINISHED", "FINISHED");
    }

    /** A clock tests can move. */
    public static final class MutableClock extends Clock {
        private volatile Instant now;

        public MutableClock(Instant start) { this.now = start; }

        public void set(Instant instant) { now = instant; }

        public void advanceSeconds(long seconds) { now = now.plusSeconds(seconds); }

        @Override public Instant instant() { return now; }

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    }
}
