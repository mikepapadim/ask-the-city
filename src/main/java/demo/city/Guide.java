package demo.city;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

/** From a question to a search, and from what was found to facts. */
@ApplicationScoped
public class Guide {

    private static final Logger LOG = Logger.getLogger("City");
    /** Fewer trips than this say little about a zone's average. */
    private static final int ENOUGH = 30;
    private static final ObjectMapper JSON = new ObjectMapper().setDefaultPropertyInclusion(JsonInclude.Include.NON_EMPTY).enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            .addHandler(new DeserializationProblemHandler() {
                @Override
                public Object handleWeirdStringValue(DeserializationContext context, Class<?> wanted, String value, String problem) {
                    return null; // a word where a number belongs is no limit
                }
            });
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");

    @Inject
    Translator translator;

    @Inject
    City city;

    /** The model loads with its first question. Better now than when somebody waits for it. */
    void warm(@Observes StartupEvent event) {
        Thread.ofPlatform().name("warm").daemon().start(() -> {
            try {
                while (city.status().months() == 0) { // the trips first: they are on the page before anybody has typed
                    if (!city.status().problem().isEmpty()) {
                        return;
                    }
                    Thread.sleep(50);
                }
                understand("Where do people go on Friday nights?");
                LOG.infof("the language model is ready after %d ms", Start.millis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (JsonProcessingException | RuntimeException e) {
                LOG.error("the language model did not start", e);
            }
        });
    }

    /** @param json the wish, for the page */
    record Understood(String json, Wish wish, Wish.Checked checked) {
    }

    Understood understand(String question) throws JsonProcessingException {
        if (question.startsWith("{")) { // a filter that somebody changed on the page
            var wish = JSON.readValue(question, Wish.class);
            return new Understood(question, wish, wish.check(city.zones()));
        }
        String raw = translator.translate(question).strip();
        int from = raw.indexOf('{');
        int to = raw.lastIndexOf('}');
        if (from < 0 || to < from) {
            throw new IllegalArgumentException("the language model gave no filter: " + raw);
        }
        raw = raw.substring(from, to + 1);
        var wish = JSON.readValue(raw, Wish.class).held(question, city.zones());
        return new Understood(JSON.writeValueAsString(wish), wish, wish.check(city.zones()));
    }

    /** The number that a zone is judged by, or NaN if there are too few trips. */
    static double value(Answer answer, String show, int zone) {
        double trips = answer.of(Search.TRIPS, zone);
        if (show.equals("trips")) {
            return trips;
        }
        return trips < Math.max(ENOUGH, answer.total(Search.TRIPS) / 2000) ? Double.NaN : average(show, trips, answer.of(Search.FARE, zone), answer.of(Search.TIP, zone), answer.of(Search.MILES, zone), answer.of(Search.MINUTES, zone));
    }

    static double overall(Answer answer, String show) {
        double trips = answer.total(Search.TRIPS);
        return show.equals("trips") ? trips
                : average(show, trips, answer.total(Search.FARE), answer.total(Search.TIP), answer.total(Search.MILES), answer.total(Search.MINUTES));
    }

    private static double average(String show, double trips, double fare, double tip, double miles, double minutes) {
        return switch (show) {
            case "fare" -> fare / 10 / trips;
            case "tipPercent" -> 100 * tip / fare;
            case "miles" -> miles / 10 / trips;
            case "minutes" -> minutes / trips;
            case "speed" -> miles / 10 / (minutes / 60);
            case "farePerMile" -> fare / miles;
            default -> trips;
        };
    }

    static String say(String show, double value) {
        return switch (show) {
            case "fare" -> String.format(Locale.ROOT, "$%.2f", value);
            case "farePerMile" -> String.format(Locale.ROOT, "$%.2f a mile", value);
            case "tipPercent" -> String.format(Locale.ROOT, "%.1f%%", value);
            case "miles" -> String.format(Locale.ROOT, "%.1f miles", value);
            case "minutes" -> String.format(Locale.ROOT, "%.0f minutes", value);
            case "speed" -> String.format(Locale.ROOT, "%.1f miles an hour", value);
            default -> String.format(Locale.ROOT, "%,.0f trips", value);
        };
    }

    static String title(String show) {
        return switch (show) {
            case "fare" -> "average fare";
            case "farePerMile" -> "average fare for a mile";
            case "tipPercent" -> "tips, as a share of the fare";
            case "miles" -> "average distance";
            case "minutes" -> "average time";
            case "speed" -> "average speed";
            default -> "number of trips";
        };
    }

    List<Integer> best(Answer answer, String show, int count, boolean lowest) {
        Comparator<Integer> order = Comparator.comparingDouble(zone -> value(answer, show, zone));
        return IntStream.range(1, Trips.ZONES).boxed().filter(zone -> value(answer, show, zone) > 0).sorted(lowest ? order : order.reversed()).limit(count).toList();
    }

    /** All that the language model gets to know about the result. */
    String facts(Wish.Checked wish, City.Found found) {
        var answer = found.answer();
        long trips = answer.total(Search.TRIPS);
        var facts = new ArrayList<String>();
        facts.add("Trips that match: " + say("trips", trips) + (wish.words().isEmpty() ? "" : " (" + String.join("; ", wish.words().values()) + ")"));
        if (trips > 0) {
            String show = wish.show();
            String side = wish.filter().arriving() ? "going to" : "starting in";
            if (!show.equals("trips")) {
                facts.add("Over all of them, " + title(show) + ": " + say(show, overall(answer, show)));
            }
            facts.add("Highest " + title(show) + ", " + side + ": " + list(answer, show, best(answer, show, 3, false)));
            if (!show.equals("trips")) {
                facts.add("Lowest " + title(show) + ", " + side + ": " + list(answer, show, best(answer, show, 2, true)));
            }
        }
        return String.join("\n", facts);
    }

    private String list(Answer answer, String show, List<Integer> best) {
        return String.join(", ", best.stream().map(zone -> city.zones().name(zone) + " (" + say(show, value(answer, show, zone)) + ")").toList());
    }

    /** Every number in the text must be one of the facts or of the question. */
    static boolean honest(String text, String facts, String question) {
        var known = NUMBER.matcher(facts + " " + question).results().map(m -> m.group().replace(",", "")).toList();
        return NUMBER.matcher(text).results().map(m -> m.group().replaceAll(",$", "").replace(",", "")).allMatch(known::contains);
    }
}
