package com.premierhub.minigame.grid;

import com.premierhub.minigame.grid.GridData.ColumnSpec;
import com.premierhub.minigame.grid.GridData.ColumnType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GridCriteria {
    public static final String REGION_SOUTH_AMERICA = "SOUTH_AMERICA";
    public static final String REGION_AFRICA = "AFRICA";
    public static final String REGION_NORDIC = "NORDIC";

    public static final List<String> SOUTH_AMERICA_COUNTRIES = List.of(
            "Brazil", "Argentina", "Uruguay", "Colombia", "Ecuador", "Paraguay", "Chile", "Peru", "Venezuela");

    public static final List<String> AFRICA_COUNTRIES = List.of(
            "Nigeria", "Senegal", "Morocco", "Ghana", "Ivory Coast", "Cameroon", "Egypt",
            "Algeria", "Mali", "Guinea", "DR Congo", "Burkina Faso", "Tunisia", "Gambia",
            "Mozambique", "South Africa", "Zambia", "Zimbabwe", "Angola", "Benin",
            "Cape Verde", "Gabon", "Kenya", "Togo", "Uganda", "Congo");

    public static final List<String> NORDIC_COUNTRIES = List.of(
            "Sweden", "Norway", "Denmark", "Finland", "Iceland");

    private static final Map<String, ColumnSpec> REGIONS = new LinkedHashMap<>();
    private static final Map<String, Set<String>> REGION_COUNTRY_SETS = new LinkedHashMap<>();
    private static final Map<String, String> COUNTRY_LABELS_VI = Map.ofEntries(
            Map.entry("Australia", "Úc"),
            Map.entry("Austria", "Áo"),
            Map.entry("Belgium", "Bỉ"),
            Map.entry("Bosnia and Herzegovina", "Bosnia và Herzegovina"),
            Map.entry("Czechia", "Séc"),
            Map.entry("DR Congo", "CHDC Congo"),
            Map.entry("Denmark", "Đan Mạch"),
            Map.entry("Egypt", "Ai Cập"),
            Map.entry("England", "Anh"),
            Map.entry("France", "Pháp"),
            Map.entry("Georgia", "Gruzia"),
            Map.entry("Germany", "Đức"),
            Map.entry("Greece", "Hy Lạp"),
            Map.entry("Italy", "Ý"),
            Map.entry("Ivory Coast", "Bờ Biển Ngà"),
            Map.entry("Japan", "Nhật Bản"),
            Map.entry("Morocco", "Ma-rốc"),
            Map.entry("Netherlands", "Hà Lan"),
            Map.entry("Northern Ireland", "Bắc Ireland"),
            Map.entry("Norway", "Na Uy"),
            Map.entry("Poland", "Ba Lan"),
            Map.entry("Portugal", "Bồ Đào Nha"),
            Map.entry("South Korea", "Hàn Quốc"),
            Map.entry("Spain", "Tây Ban Nha"),
            Map.entry("Sweden", "Thụy Điển"),
            Map.entry("Switzerland", "Thụy Sĩ"),
            Map.entry("Turkey", "Thổ Nhĩ Kỳ"),
            Map.entry("USA", "Mỹ"),
            Map.entry("Wales", "Xứ Wales")
    );

    private static final Map<String, String> CLUB_CODES = Map.ofEntries(
            Map.entry("arsenal", "ARS"),
            Map.entry("aston villa", "AVL"),
            Map.entry("bournemouth", "BOU"),
            Map.entry("brentford", "BRE"),
            Map.entry("brighton", "BHA"),
            Map.entry("chelsea", "CHE"),
            Map.entry("coventry", "COV"),
            Map.entry("crystal palace", "CRY"),
            Map.entry("everton", "EVE"),
            Map.entry("fulham", "FUL"),
            Map.entry("hull", "HUL"),
            Map.entry("ipswich", "IPS"),
            Map.entry("leeds", "LEE"),
            Map.entry("liverpool", "LIV"),
            Map.entry("manchester city", "MCI"),
            Map.entry("manchester united", "MUN"),
            Map.entry("newcastle", "NEW"),
            Map.entry("nottingham forest", "NFO"),
            Map.entry("sunderland", "SUN"),
            Map.entry("tottenham", "TOT")
    );

    static {
        registerRegion(REGION_SOUTH_AMERICA, "Nam Mỹ", SOUTH_AMERICA_COUNTRIES);
        registerRegion(REGION_AFRICA, "Châu Phi", AFRICA_COUNTRIES);
        registerRegion(REGION_NORDIC, "Bắc Âu", NORDIC_COUNTRIES);
    }

    private GridCriteria() { }

    private static void registerRegion(String code, String label, List<String> countries) {
        REGIONS.put(code, new ColumnSpec(ColumnType.REGION, code, label, countries));
        REGION_COUNTRY_SETS.put(code, Set.copyOf(countries));
    }

    public static String normalizeNationality(String raw) {
        if (raw == null) return null;
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.equalsIgnoreCase("Côte d'Ivoire") || trimmed.equalsIgnoreCase("Cote d'Ivoire")) {
            return "Ivory Coast";
        }
        return trimmed;
    }

    public static List<ColumnSpec> allRegions() {
        return List.copyOf(REGIONS.values());
    }

    public static ColumnSpec countryColumn(String rawCountry) {
        String normalized = normalizeNationality(rawCountry);
        if (normalized == null) throw new IllegalArgumentException("Country code cannot be blank");
        String label = COUNTRY_LABELS_VI.getOrDefault(normalized, normalized);
        return new ColumnSpec(ColumnType.COUNTRY, normalized, label, List.of(normalized));
    }

    public static ColumnSpec fromStored(ColumnType type, String code) {
        if (type == ColumnType.REGION) {
            ColumnSpec spec = REGIONS.get(code);
            if (spec == null) throw new IllegalArgumentException("Unknown grid region: " + code);
            return spec;
        }
        return countryColumn(code);
    }

    public static boolean matches(ColumnSpec column, String rawNationality) {
        String normalized = normalizeNationality(rawNationality);
        if (normalized == null) return false;
        if (column.type() == ColumnType.COUNTRY) {
            return column.code().equalsIgnoreCase(normalized);
        }
        Set<String> members = REGION_COUNTRY_SETS.get(column.code());
        return members != null && members.contains(normalized);
    }

    public static boolean isEngland(ColumnSpec column) {
        return column.type() == ColumnType.COUNTRY && "England".equalsIgnoreCase(column.code());
    }

    /**
     * Returns true if two columns overlap so a single player could match both.
     * Guarantees every player matches at most one column in a valid grid.
     */
    public static boolean conflicts(ColumnSpec a, ColumnSpec b) {
        if (a.type() == b.type() && a.code().equalsIgnoreCase(b.code())) {
            return true;
        }
        if (a.type() == ColumnType.COUNTRY && b.type() == ColumnType.REGION) {
            return matches(b, a.code());
        }
        if (b.type() == ColumnType.COUNTRY && a.type() == ColumnType.REGION) {
            return matches(a, b.code());
        }
        if (a.type() == ColumnType.REGION && b.type() == ColumnType.REGION) {
            Set<String> setA = REGION_COUNTRY_SETS.getOrDefault(a.code(), Set.of());
            Set<String> setB = REGION_COUNTRY_SETS.getOrDefault(b.code(), Set.of());
            for (String country : setA) {
                if (setB.contains(country)) return true;
            }
        }
        return false;
    }

    public static String clubCode(String clubName) {
        if (clubName == null || clubName.isBlank()) return "CLB";
        String lower = clubName.toLowerCase(Locale.ROOT);
        for (var entry : CLUB_CODES.entrySet()) {
            if (lower.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        String letters = clubName.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
        return letters.length() >= 3 ? letters.substring(0, 3) : (letters.isEmpty() ? "CLB" : letters);
    }

    public static String comboSignature(List<Integer> clubIds, List<ColumnSpec> cols) {
        List<Integer> sortedClubs = new ArrayList<>(clubIds);
        sortedClubs.sort(Integer::compareTo);
        List<String> sortedCols = cols.stream().map(ColumnSpec::key).sorted().toList();
        return sortedClubs.get(0) + "," + sortedClubs.get(1) + "," + sortedClubs.get(2)
                + "|" + sortedCols.get(0) + "," + sortedCols.get(1) + "," + sortedCols.get(2);
    }
}
