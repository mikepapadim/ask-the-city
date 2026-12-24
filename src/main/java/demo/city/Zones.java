package demo.city;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The 263 taxi zones of New York, and the names that people have for them. */
final class Zones {

    private static final Map<String, List<Integer>> ALSO = Map.ofEntries(
            Map.entry("airport", List.of(1, 132, 138)), Map.entry("airports", List.of(1, 132, 138)), Map.entry("jfk", List.of(132)), Map.entry("kennedy", List.of(132)),
            Map.entry("laguardia", List.of(138)), Map.entry("la guardia", List.of(138)), Map.entry("lga", List.of(138)), Map.entry("newark", List.of(1)), Map.entry("ewr", List.of(1)),
            Map.entry("wall street", List.of(87, 88, 261)), Map.entry("wall st", List.of(87, 88, 261)), Map.entry("financial district", List.of(87, 88, 261)), Map.entry("fidi", List.of(87, 88, 261)),
            Map.entry("midtown", List.of(161, 162, 163, 164, 230, 100, 186, 48)), Map.entry("broadway", List.of(230, 48, 163)), Map.entry("theater district", List.of(230)), Map.entry("theatre district", List.of(230)),
            Map.entry("grand central", List.of(162, 161, 170)), Map.entry("chelsea", List.of(68, 246)), Map.entry("hudson yards", List.of(246)), Map.entry("hells kitchen", List.of(48, 50)),
            Map.entry("dumbo", List.of(66)), Map.entry("the village", List.of(113, 114, 249, 158, 79)), Map.entry("koreatown", List.of(164)), Map.entry("yankee stadium", List.of(247, 69)),
            Map.entry("downtown", List.of(12, 13, 45, 87, 88, 125, 144, 148, 209, 211, 231, 232, 261)), Map.entry("lower manhattan", List.of(12, 13, 45, 87, 88, 125, 144, 148, 209, 211, 231, 232, 261)));

    private final String[] names = new String[Trips.ZONES];
    private final String[] boroughs = new String[Trips.ZONES];
    private final Set<String> known = new HashSet<>(ALSO.keySet());

    Zones() throws IOException {
        Arrays.fill(names, "");
        Arrays.fill(boroughs, "");
        try (var in = Zones.class.getResourceAsStream("/META-INF/resources/zones.json")) {
            for (JsonNode zone : new ObjectMapper().readTree(in)) {
                int id = zone.get("id").asInt();
                names[id] = zone.get("name").asText();
                boroughs[id] = zone.get("borough").asText();
                known.add(plain(boroughs[id]));
                for (String part : names[id].split("/")) {
                    known.add(plain(part));
                    known.add(plain(part).replaceAll(" (north|south|east|west)$", ""));
                }
            }
        }
        known.add("harlem");
    }

    /** The first place that a question names, or null. */
    String mentioned(String question) {
        String[] words = plain(question).split(" ");
        for (int length = 4; length > 0; length--) {
            for (int i = 0; i + length <= words.length; i++) {
                String part = String.join(" ", Arrays.copyOfRange(words, i, i + length));
                if (known.contains(part)) {
                    return part;
                }
            }
        }
        return null;
    }

    String name(int zone) {
        return names[zone];
    }

    /** @return no zones at all if nothing has that name */
    BitSet find(String place) {
        var found = new BitSet();
        if (place.startsWith("=")) { // the page knows the exact name
            for (int zone = 1; zone < Trips.ZONES; zone++) {
                if (names[zone].equals(place.substring(1))) {
                    found.set(zone);
                }
            }
            return found;
        }
        String wanted = plain(place);
        if (wanted.isEmpty()) {
            return found;
        }
        if (ALSO.containsKey(wanted)) {
            ALSO.get(wanted).forEach(found::set);
            return found;
        }
        for (int zone = 1; zone < Trips.ZONES; zone++) {
            if (plain(boroughs[zone]).equals(wanted)) {
                found.set(zone);
            }
        }
        if (found.isEmpty()) {
            String[] words = wanted.split(" ");
            for (int zone = 1; zone < Trips.ZONES; zone++) {
                var name = List.of(plain(names[zone]).split(" "));
                if (Arrays.stream(words).allMatch(word -> name.stream().anyMatch(part -> part.equals(word) || word.length() > 3 && part.startsWith(word)))) {
                    found.set(zone);
                }
            }
        }
        if (found.isEmpty() && wanted.endsWith(" airport")) {
            return find(wanted.substring(0, wanted.length() - 8));
        }
        return found;
    }

    private static String plain(String name) {
        return name.toLowerCase(Locale.ROOT).replace("'", "").replaceAll("[^a-z0-9]+", " ").replaceAll("\\bsquare\\b", "sq").replaceAll("\\bheight\\b", "heights").replaceAll("\\b(the|neighborhood|area|nyc|borough)\\b", "").replaceAll(" +", " ").trim();
    }
}
