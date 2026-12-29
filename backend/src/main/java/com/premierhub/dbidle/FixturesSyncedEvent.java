package com.premierhub.dbidle;

/** Published after a football-data sync has committed, so the in-memory match schedule reads the new times. */
public record FixturesSyncedEvent(int fixtures) { }
