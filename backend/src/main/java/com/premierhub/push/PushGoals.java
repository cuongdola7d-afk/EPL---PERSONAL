package com.premierhub.push;

import com.premierhub.live.LiveMatchState.GoalEvent;
import com.premierhub.live.LiveMatchState.PlayerEvent;
import com.premierhub.live.LiveScoreService;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Pure rules for scorer names and red cards in notifications. A goal is identified by player, side (the side
 * the goal counts for, also for own goals), own goal and occurrence ("the 2nd goal of this player for this side"),
 * never by its position in FPL's list. Names are used only when the list agrees with the score.
 */
final class PushGoals {
    /** A goal announced without a name: its scorer is not known yet. */
    static final String PLACEHOLDER = "?";
    private static final String DASH = " \u2013 ";

    record Goal(String key, String side, boolean ownGoal, int occurrence, String name) {
        String id() { return key + "|" + side + "|" + (ownGoal ? 1 : 0) + "|" + occurrence; }
        boolean named() { return !name.isEmpty(); }
        boolean placeholder() { return PLACEHOLDER.equals(key); }
    }

    record Card(String key, String side, String name) {
        String id() { return key + "|" + side; }
        boolean named() { return !name.isEmpty(); }
    }

    private static final Comparator<Goal> ORDER = Comparator.comparing(Goal::side, Comparator.reverseOrder())
            .thenComparing(Goal::key).thenComparing(Goal::ownGoal).thenComparingInt(Goal::occurrence);

    private PushGoals() { }

    // ---- goals ----

    /** Goals of one live read, with occurrences; null (no live data) is an empty list. */
    static List<Goal> fromLive(List<GoalEvent> events) {
        if (events == null) return List.of();
        Map<String, Integer> seen = new HashMap<>();
        List<Goal> goals = new ArrayList<>();
        for (GoalEvent event : events) {
            if (event == null) continue;
            String side = "away".equals(event.side()) ? "A" : "H";
            String key = key(event.playerId(), event.fplElementId());
            String base = key + "|" + side + "|" + event.ownGoal();
            int occurrence = seen.merge(base, 1, Integer::sum);
            goals.add(new Goal(key, side, event.ownGoal(), occurrence, clean(event.playerName())));
        }
        goals.sort(ORDER);
        return List.copyOf(goals);
    }

    /** True when the list has exactly as many goals for each side as the score. */
    static boolean matches(List<Goal> goals, int home, int away) {
        return count(goals, "H") == home && count(goals, "A") == away;
    }

    /**
     * Exactly {@code home}/{@code away} goals per side: extra entries are dropped (unknown ones first), missing
     * ones become placeholders. The handled goals are always kept consistent with the announced score.
     */
    static List<Goal> normalize(List<Goal> goals, int home, int away) {
        List<Goal> result = new ArrayList<>();
        for (String side : List.of("H", "A")) {
            int target = "H".equals(side) ? home : away;
            List<Goal> mine = new ArrayList<>(goals.stream().filter(g -> g.side().equals(side)).toList());
            mine.sort(Comparator.comparing(Goal::placeholder).thenComparing(Goal::id));
            while (mine.size() > target) mine.remove(mine.size() - 1);
            int next = mine.stream().filter(Goal::placeholder).mapToInt(Goal::occurrence).max().orElse(0);
            while (mine.size() < target) mine.add(new Goal(PLACEHOLDER, side, false, ++next, ""));
            result.addAll(mine);
        }
        result.sort(ORDER);
        return List.copyOf(result);
    }

    /** Placeholders for goals announced without names, numbered after those already in {@code seen}. */
    static List<Goal> placeholders(List<Goal> seen, int home, int away) {
        List<Goal> result = new ArrayList<>();
        for (String side : List.of("H", "A")) {
            int next = seen.stream().filter(g -> g.placeholder() && g.side().equals(side))
                    .mapToInt(Goal::occurrence).max().orElse(0);
            for (int i = 0; i < ("H".equals(side) ? home : away); i++) result.add(new Goal(PLACEHOLDER, side, false, ++next, ""));
        }
        return List.copyOf(result);
    }

    /**
     * The new goals of a score increase, when they can be named: the current list minus the goals already
     * handled must be exactly the increase on each side, and every one of them must have a name.
     */
    static Optional<List<Goal>> newGoals(List<Goal> seen, List<Goal> current, int homeUp, int awayUp) {
        Set<String> handled = ids(seen);
        List<Goal> added = current.stream().filter(g -> !handled.contains(g.id())).toList();
        if (count(added, "H") != homeUp || count(added, "A") != awayUp) return Optional.empty();
        if (!added.stream().allMatch(Goal::named)) return Optional.empty();
        return Optional.of(added);
    }

    /**
     * Same score, other scorers: which handled goal (by id) becomes which current goal. Per side, goals announced
     * without a name are filled first, then goals FPL no longer lists are replaced. Empty when nothing changed.
     */
    static Map<String, Goal> revision(List<Goal> seen, List<Goal> current) {
        Set<String> now = ids(current);
        Set<String> known = new LinkedHashSet<>();
        for (Goal g : seen) if (!g.placeholder()) known.add(g.id());
        Map<String, Goal> mapping = new LinkedHashMap<>();
        for (String side : List.of("H", "A")) {
            List<Goal> targets = new ArrayList<>();
            seen.stream().filter(g -> g.side().equals(side) && g.placeholder())
                    .sorted(Comparator.comparingInt(Goal::occurrence)).forEach(targets::add);
            seen.stream().filter(g -> g.side().equals(side) && !g.placeholder() && !now.contains(g.id()))
                    .sorted(Comparator.comparing(Goal::id)).forEach(targets::add);
            List<Goal> sources = current.stream().filter(g -> g.side().equals(side) && !known.contains(g.id()))
                    .sorted(Comparator.comparing(Goal::id)).toList();
            for (int i = 0; i < Math.min(targets.size(), sources.size()); i++) mapping.put(targets.get(i).id(), sources.get(i));
        }
        return mapping;
    }

    static boolean sameGoals(List<Goal> a, List<Goal> b) {
        return a.size() == b.size() && ids(a).equals(ids(b))
                && names(a).equals(names(b));
    }

    /** "Bàn thắng! A ghi bàn", "... A và B ghi bàn, C phản lưới"; without every name: "Bàn thắng cho X!". */
    static String title(List<Goal> goals, String homeName, String awayName) {
        if (goals.isEmpty() || !goals.stream().allMatch(Goal::named)) {
            return "Bàn thắng cho " + teams(goals.stream().map(Goal::side).toList(), homeName, awayName) + "!";
        }
        List<String> parts = new ArrayList<>();
        List<String> scored = distinct(goals.stream().filter(g -> !g.ownGoal()).map(Goal::name).toList());
        List<String> own = distinct(goals.stream().filter(Goal::ownGoal).map(Goal::name).toList());
        if (!scored.isEmpty()) parts.add(join(scored) + " ghi bàn");
        if (!own.isEmpty()) parts.add(join(own) + " phản lưới");
        return "Bàn thắng! " + String.join(", ", parts);
    }

    /** "Bruno Fernandes", "A + B", "?" when a name is missing; for the PUSH_EVENT log line. */
    static String who(List<Goal> goals) {
        if (goals.isEmpty()) return "-";
        if (!goals.stream().allMatch(Goal::named)) return "?";
        return String.join("+", goals.stream().map(g -> g.name() + (g.ownGoal() ? " (OG)" : "")).toList());
    }

    static String encode(List<Goal> goals) {
        StringBuilder out = new StringBuilder();
        for (Goal g : goals) {
            if (!out.isEmpty()) out.append('\n');
            out.append(g.key()).append('|').append(g.side()).append('|').append(g.ownGoal() ? 1 : 0).append('|')
                    .append(g.occurrence()).append('|').append(g.name());
        }
        return out.toString();
    }

    static List<Goal> decode(String text) {
        if (text == null) return null;
        List<Goal> goals = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (line.isEmpty()) continue;
            String[] p = line.split("\\|", 5);
            if (p.length < 5) continue;
            goals.add(new Goal(p[0], p[1], "1".equals(p[2]), Integer.parseInt(p[3]), p[4]));
        }
        goals.sort(ORDER);
        return List.copyOf(goals);
    }

    // ---- red cards ----

    static List<Card> cardsFromLive(List<PlayerEvent> events) {
        if (events == null) return List.of();
        Map<String, Card> cards = new TreeMap<>();
        for (PlayerEvent event : events) {
            if (event == null) continue;
            Card card = new Card(key(event.playerId(), event.fplElementId()), "away".equals(event.side()) ? "A" : "H",
                    clean(event.playerName()));
            cards.putIfAbsent(card.id(), card);
        }
        return List.copyOf(cards.values());
    }

    /** "Thẻ đỏ! Murillo", "Thẻ đỏ! A và B"; without every name: "Thẻ đỏ cho Nottingham Forest!". */
    static String redCardTitle(List<Card> cards, String homeName, String awayName) {
        if (cards.isEmpty() || !cards.stream().allMatch(Card::named)) {
            return "Thẻ đỏ cho " + teams(cards.stream().map(Card::side).toList(), homeName, awayName) + "!";
        }
        return "Thẻ đỏ! " + join(distinct(cards.stream().map(Card::name).toList()));
    }

    static String whoCards(List<Card> cards) {
        if (!cards.stream().allMatch(Card::named)) return "?";
        return String.join("+", cards.stream().map(Card::name).toList());
    }

    static String encodeCards(List<Card> cards) {
        StringBuilder out = new StringBuilder();
        for (Card c : cards) {
            if (!out.isEmpty()) out.append('\n');
            out.append(c.key()).append('|').append(c.side()).append('|').append(c.name());
        }
        return out.toString();
    }

    static List<Card> decodeCards(String text) {
        if (text == null) return null;
        Map<String, Card> cards = new TreeMap<>();
        for (String line : text.split("\n")) {
            String[] p = line.split("\\|", 3);
            if (p.length < 3) continue;
            Card card = new Card(p[0], p[1], p[2]);
            cards.putIfAbsent(card.id(), card);
        }
        return List.copyOf(cards.values());
    }

    // ---- text ----

    /** "Man Utd 1 – 0 Nottingham Forest · 24’"; without a minute the " · 24’" part is left out. */
    static String scoreLine(String homeName, String awayName, int home, int away, Integer minute) {
        String line = PushClubNames.shortName(homeName) + " " + home + DASH + away + " " + PushClubNames.shortName(awayName);
        return minute != null && minute > 0 ? line + " \u00b7 " + minute + "\u2019" : line;
    }

    static String join(List<String> names) {
        if (names.size() <= 1) return names.isEmpty() ? "" : names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " và " + names.get(names.size() - 1);
    }

    private static String teams(List<String> sides, String homeName, String awayName) {
        List<String> names = new ArrayList<>();
        if (sides.contains("H") || sides.isEmpty()) names.add(PushClubNames.shortName(homeName));
        if (sides.contains("A")) names.add(PushClubNames.shortName(awayName));
        return join(names);
    }

    private static String key(Integer playerId, Integer fplElementId) {
        if (playerId != null) return "p" + playerId;
        if (fplElementId != null && fplElementId > 0) return "e" + fplElementId;
        return "u";
    }

    /** Unknown names become "" (no name); separators of the stored text never reach it. */
    private static String clean(String name) {
        if (name == null) return "";
        String trimmed = name.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim();
        return trimmed.equals(LiveScoreService.UNKNOWN_PLAYER_NAME) ? "" : trimmed;
    }

    private static List<String> distinct(List<String> names) {
        return List.copyOf(new LinkedHashSet<>(names));
    }

    private static Set<String> ids(List<Goal> goals) {
        Set<String> ids = new LinkedHashSet<>();
        for (Goal g : goals) ids.add(g.id());
        return ids;
    }

    private static List<String> names(List<Goal> goals) {
        return goals.stream().map(Goal::name).toList();
    }

    private static int count(List<Goal> goals, String side) {
        return (int) goals.stream().filter(g -> g.side().equals(side)).count();
    }
}
