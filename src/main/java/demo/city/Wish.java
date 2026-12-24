package demo.city;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** What the language model understood. Everything that the question does not mention is null. */
@JsonIgnoreProperties(ignoreUnknown = true)
record Wish(List<String> from, List<String> to, List<Double> hours, List<String> days, List<String> months, List<String> dates, List<Double> miles, List<Double> minutes, List<Double> fare,
        List<Double> tip, List<Double> tipPercent, List<Double> people, String paid, String show, String side) {

    static final List<String> SHOWS = List.of("trips", "fare", "tipPercent", "miles", "minutes", "speed", "farePerMile");

    /** @param words what each part of the filter does, for people to check @param unknown names and dates that nobody could make sense of */
    record Checked(Filter filter, String show, Map<String, String> words, List<String> unknown) {
    }

    private static final Pattern DAY = Pattern.compile("(mon|tues|wednes|thurs|fri|satur|sun)day|week|workday|commut");
    private static final Pattern TIME = Pattern.compile("\\b\\d{1,2}(:\\d\\d)?( ?[ap]\\.?m|h\\b)|o'?clock|between|after|before|until|night|morning|evening|afternoon|noon|lunch|dinner|breakfast|rush|early|late|dawn|commut|hour|dark");
    private static final Pattern CLOCK = Pattern.compile("(after |before |until |from |since |at )?\\b(1[0-2]|[1-9])(?::00)? ?([ap])?\\.?(?:m\\b)?(?: ?(?:-|to|and|until) ?(1[0-2]|[1-9])(?::00)?)? ?([ap])\\.?m\\b");
    private static final Pattern FIGURE = Pattern.compile("\\d+(\\.\\d+)?");
    private static final List<String> FIGURES = List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve");

    // tag::wish[]
    /** The language model must not make anything up: what the question does not say is dropped, and a place that it says is not lost. */
    Wish held(String question, Zones zones) {
        String said = question.toLowerCase(Locale.ROOT);
        var from = named(this.from, said);
        var to = named(this.to, said);
        String place = zones.mentioned(question);
        if (place != null && from.isEmpty() && (to.isEmpty() || !said.matches(".*\\b(to|for|at|into|towards|reach|arriv\\w*|end\\w*)\\b.*"))) {
            from = List.of(place); // "in Harlem": trips that start there
            to = List.of();
        }
        return new Wish(from, to, clock(said, TIME.matcher(said).find() ? hours : null), DAY.matcher(said).find() ? days : null,
                months == null ? null : months.stream().filter(m -> m != null && m.length() > 2 && (said.contains(m.substring(0, 3).toLowerCase(Locale.ROOT)) || said.matches(".*(summer|autumn|fall|winter|spring).*"))).toList(),
                dates, distance(said), figures(minutes, said + (said.contains("hour") ? " 60 120 30" : "")), figures(fare, said), figures(tip, said),
                figures(tipPercent, said), figures(people, said), paid != null && said.matches(".*(cash|card|credit).*") ? paid : null, show, side);
    }

    /** A time that is written as a time needs no language model. */
    private static List<Double> clock(String said, List<Double> guess) {
        var time = CLOCK.matcher(said);
        if (!time.find()) {
            return guess;
        }
        double first = hour(time.group(2), time.group(3) != null ? time.group(3) : time.group(5));
        if (time.group(4) != null) {
            return List.of(first, hour(time.group(4), time.group(5)));
        }
        return switch (String.valueOf(time.group(1)).trim()) {
            case "after", "from", "since" -> List.of(first, first < 5 ? 5.0 : 24.0);
            case "before", "until" -> List.of(0.0, first);
            default -> List.of(first, first + 1);
        };
    }

    private static double hour(String number, String half) {
        return Integer.parseInt(number) % 12 + ("p".equals(half) ? 12 : 0);
    }

    private static List<String> named(List<String> places, String said) {
        return places == null ? List.of() : places.stream().filter(place -> place != null && !place.matches("(?i)(new york|nyc)( city)?") && Arrays.stream(place.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")).anyMatch(word -> word.length() > 2 && !word.equals("the") && said.contains(word.length() > 5 ? word.substring(0, 5) : word))).toList();
    }

    private List<Double> distance(String said) {
        if (said.matches(".*\\blong (taxi |airport )?(trip|ride|journey).*")) {
            return Arrays.asList(10.0, null);
        }
        return said.matches(".*\\bshort (taxi |airport )?(trip|ride|journey).*") ? Arrays.asList(null, 1.0) : figures(miles, said);
    }

    private static List<Double> figures(List<Double> limits, String said) {
        var there = FIGURE.matcher(said.replace(",", "")).results().map(m -> Double.parseDouble(m.group())).collect(Collectors.toCollection(ArrayList::new));
        IntStream.range(0, FIGURES.size()).filter(i -> said.contains(FIGURES.get(i))).forEach(i -> there.add((double) i));
        return limits == null || limits.stream().anyMatch(limit -> limit != null && limit != 0 && !there.contains(limit)) ? null : limits;
    }

    /** From words to bits. Java does this, not the language model: a place is found on the map, or it is not. */
    Checked check(Zones zones) {
        var filter = new Filter();
        var words = new LinkedHashMap<String, String>();
        var unknown = new ArrayList<String>();
        places(from, Filter.FROM, "from", zones, filter, words, unknown);
        places(to, Filter.TO, "to", zones, filter, words, unknown);

        var weekdays = days(days, unknown);
        int begin = hours == null || hours.isEmpty() || hours.get(0) == null ? 0 : (int) Math.clamp(Math.floor(hours.get(0)), 0, 24) % 24;
        int end = hours == null || hours.size() < 2 || hours.get(1) == null ? 24 : (int) Math.clamp(Math.ceil(hours.get(1)), 0, 24);
        end = end == 0 || end == begin ? 24 : end;
        int until = end;
        filter.only(Filter.HOURS, bit -> {
            int day = bit / 24;
            int hour = bit % 24;
            if (begin < until) {
                return hour >= begin && hour < until && weekdays.get(day);
            }
            return hour >= begin && weekdays.get(day) || hour < until && weekdays.get((day + 6) % 7); // the night belongs to the day before
        });
        if (weekdays.cardinality() < 7) {
            words.put("days", names(weekdays));
        }
        if (begin != 0 || until != 24) {
            words.put("hours", clock(begin) + " to " + clock(until));
        }
        calendar(filter, words, unknown);

        between(miles, Filter.MILES, 100, "miles", "miles", filter, words);
        between(minutes, Filter.MINUTES, 1, "minutes", "minutes", filter, words);
        between(fare, Filter.FARE, 10, "fare", "dollars fare", filter, words);
        between(tip, Filter.TIP, 10, "tip", "dollars tip", filter, words);
        between(tipPercent, Filter.TIP_PERCENT, 1, "tipPercent", "% tip", filter, words);
        if (some(people)) {
            double least = least(people);
            double most = most(people);
            filter.only(Filter.PEOPLE, n -> n >= Math.max(1, least) && n <= most);
            words.put("people", least == 1 && most == 1 ? "one passenger" : range(least, most) + " passengers");
        }
        if ("cash".equalsIgnoreCase(paid) || "card".equalsIgnoreCase(paid)) {
            boolean cash = "cash".equalsIgnoreCase(paid);
            filter.only(Filter.PAID, kind -> kind == (cash ? 2 : 1));
            words.put("paid", "paid by " + paid.toLowerCase(Locale.ROOT));
        } else if ("tipPercent".equals(show) || some(tip) || some(tipPercent)) {
            filter.only(Filter.PAID, kind -> kind == 1); // the city does not know about tips in cash
            words.put("paid", "paid by card");
        }
        filter.side("to".equalsIgnoreCase(side));
        return new Checked(filter, show != null && SHOWS.contains(show) ? show : "trips", words, unknown);
    }
    // end::wish[]

    private static void places(List<String> names, int row, String way, Zones zones, Filter filter, Map<String, String> words, List<String> unknown) {
        if (names == null || names.isEmpty()) {
            return;
        }
        var all = new BitSet();
        var known = new ArrayList<String>();
        for (String name : names) {
            var found = name == null ? new BitSet() : zones.find(name);
            all.or(found);
            (found.isEmpty() ? unknown : known).add(String.valueOf(name).replace("=", ""));
        }
        if (!all.isEmpty()) {
            filter.only(row, all::get);
            words.put(way, way + " " + String.join(" or ", known));
        }
    }

    private static BitSet days(List<String> days, List<String> unknown) {
        var result = new BitSet();
        for (String name : days == null ? List.<String>of() : days) {
            String day = String.valueOf(name).toLowerCase(Locale.ROOT);
            if (day.startsWith("weekend")) {
                result.set(5, 7);
            } else if (day.startsWith("weekday") || day.startsWith("workday")) {
                result.set(0, 5);
            } else {
                boolean known = false;
                for (var one : DayOfWeek.values()) {
                    if (day.length() >= 3 && one.name().toLowerCase(Locale.ROOT).startsWith(day.substring(0, 3))) {
                        result.set(one.ordinal());
                        known = true;
                    }
                }
                if (!known) {
                    unknown.add(day);
                }
            }
        }
        if (result.isEmpty()) {
            result.set(0, 7);
        }
        return result;
    }

    private void calendar(Filter filter, Map<String, String> words, List<String> unknown) {
        var wanted = new BitSet();
        var said = new ArrayList<String>();
        for (String name : months == null ? List.<String>of() : months) {
            Month month = null;
            for (var one : Month.values()) {
                if (name != null && name.length() >= 3 && one.name().startsWith(name.substring(0, 3).toUpperCase(Locale.ROOT))) {
                    month = one;
                }
            }
            if (month == null) {
                unknown.add(String.valueOf(name));
                continue;
            }
            for (int day = 0; day < 384; day++) {
                if (Trips.FIRST_DAY.plusDays(day).getMonth() == month) {
                    wanted.set(day);
                }
            }
            said.add(title(month.name()));
        }
        for (String text : dates == null ? List.<String>of() : dates) {
            try {
                String[] ends = String.valueOf(text).split("/|\\.\\.| to ");
                var first = LocalDate.parse(ends[0].trim());
                var last = LocalDate.parse(ends[ends.length - 1].trim());
                int from = (int) (first.toEpochDay() - Trips.FIRST_DAY.toEpochDay());
                int to = (int) (last.toEpochDay() - Trips.FIRST_DAY.toEpochDay());
                if (to < 0 || from >= 365 || to < from) {
                    unknown.add(text + " (the trips are from July 2025 to June 2026)");
                    continue;
                }
                wanted.set(Math.max(0, from), Math.min(384, to + 1));
                said.add(first.equals(last) ? first.toString() : first + " to " + last);
            } catch (java.time.format.DateTimeParseException e) {
                unknown.add(String.valueOf(text));
            }
        }
        if (!wanted.isEmpty()) {
            filter.only(Filter.DAYS, wanted::get);
            words.put("dates", String.join(", ", said));
        }
    }

    private static void between(List<Double> limits, int pair, int unit, String key, String what, Filter filter, Map<String, String> words) {
        if (some(limits)) {
            filter.between(pair, least(limits) * unit, most(limits) * unit);
            words.put(key, range(least(limits), most(limits)) + (what.startsWith("%") ? "" : " ") + what);
        }
    }

    private static boolean some(List<Double> limits) {
        return limits != null && (least(limits) > 0 || most(limits) < 1e6);
    }

    private static double least(List<Double> limits) {
        return limits.isEmpty() || limits.get(0) == null ? 0 : limits.get(0);
    }

    private static double most(List<Double> limits) {
        return limits.size() < 2 || limits.get(1) == null ? 1e6 : limits.get(1);
    }

    private static String range(double least, double most) {
        return most >= 1e6 ? "at least " + number(least) : least <= 0 ? "at most " + number(most) : least == most ? number(least) : number(least) + " to " + number(most);
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    private static String clock(int hour) {
        return hour % 24 == 0 ? "midnight" : hour == 12 ? "noon" : hour < 12 ? hour + " am" : hour - 12 + " pm";
    }

    private static String names(BitSet days) {
        if (days.cardinality() == 2 && days.get(5) && days.get(6)) {
            return "weekends";
        }
        if (days.cardinality() == 5 && !days.get(5) && !days.get(6)) {
            return "weekdays";
        }
        var names = new ArrayList<String>();
        days.stream().forEach(day -> names.add(title(DayOfWeek.of(day + 1).name())));
        return String.join(", ", names);
    }

    private static String title(String name) {
        return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
    }
}
