package com.premierhub.push;

import java.util.Locale;
import java.util.Map;

/** Familiar short club names for notification text ("Man Utd", "Nottingham Forest"...). */
final class PushClubNames {
    private static final Map<String, String> SHORT = Map.ofEntries(
            Map.entry("afc bournemouth", "Bournemouth"),
            Map.entry("brighton & hove albion", "Brighton"),
            Map.entry("brighton and hove albion", "Brighton"),
            Map.entry("coventry city", "Coventry"),
            Map.entry("hull city", "Hull"),
            Map.entry("ipswich town", "Ipswich"),
            Map.entry("leeds united", "Leeds"),
            Map.entry("leicester city", "Leicester"),
            Map.entry("manchester city", "Man City"),
            Map.entry("manchester united", "Man Utd"),
            Map.entry("newcastle united", "Newcastle"),
            Map.entry("nottingham forest", "Nottingham Forest"),
            Map.entry("tottenham hotspur", "Tottenham"),
            Map.entry("west ham united", "West Ham"),
            Map.entry("wolverhampton wanderers", "Wolves"),
            Map.entry("sheffield united", "Sheffield Utd"),
            Map.entry("west bromwich albion", "West Brom")
    );

    private PushClubNames() { }

    static String shortName(String name) {
        if (name == null || name.isBlank()) return "?";
        String stripped = name.trim().replaceAll("(?i)\\s+A?FC$", "").trim();
        String mapped = SHORT.get(stripped.toLowerCase(Locale.ROOT));
        if (mapped != null) return mapped;
        mapped = SHORT.get(("afc " + stripped).toLowerCase(Locale.ROOT));
        return mapped != null ? mapped : stripped;
    }
}
