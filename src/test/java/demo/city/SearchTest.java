package demo.city;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.YearMonth;
import java.util.List;
import java.util.SplittableRandom;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Needs a GPU, but no language model and no download. */
class SearchTest {

    private static final int COUNT = 300_000;

    private static Trips trips() {
        var random = new SplittableRandom(7);
        var places = new int[COUNT];
        var way = new int[COUNT];
        var money = new int[COUNT];
        for (int i = 0; i < COUNT; i++) {
            int day = random.nextInt(365);
            int hour = (Trips.FIRST_DAY.plusDays(day).getDayOfWeek().getValue() - 1) * 24 + random.nextInt(24);
            places[i] = 1 + random.nextInt(263) << 23 | 1 + random.nextInt(263) << 14 | hour << 6 | random.nextInt(8) << 3 | random.nextInt(6);
            way[i] = day << 23 | 10 + random.nextInt(7990) << 10 | 1 + random.nextInt(299);
            money[i] = 10 + random.nextInt(9990) << 16 | random.nextInt(3000);
        }
        return Trips.of(YearMonth.of(2025, 7), places, way, money);
    }

    private static Wish wish(String json) throws Exception {
        return new ObjectMapper().enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY).readValue(json, Wish.class);
    }

    @Test
    void theGpuCountsLikePlainJava() throws Exception {
        var zones = new Zones();
        try (var search = new Search(trips())) {
            for (String json : List.of("{}", "{\"from\":[\"Manhattan\"],\"hours\":[22,5],\"days\":[\"Friday\"],\"side\":\"to\"}", "{\"to\":[\"airports\"],\"tipPercent\":[20,null],\"miles\":[2,30]}",
                    "{\"people\":[1,2],\"paid\":\"cash\",\"months\":[\"December\"],\"fare\":[20,400],\"minutes\":[null,100]}", "{\"dates\":[\"2025-12-31\"],\"tip\":[5,null]}")) {
                var filter = wish(json).check(zones).filter();
                var gpu = new Answer();
                var plain = new Answer();
                search.run(filter, gpu);
                search.check(filter, plain);
                assertArrayEquals(plain.tally, gpu.tally, json);
                assertArrayEquals(plain.flows, gpu.flows, json);
                assertTrue(plain.total(Search.TRIPS) > 0, json);
                System.out.printf("%,d of %,d trips: %s%n", gpu.total(Search.TRIPS), gpu.looked, json);
            }
            var everything = new Answer();
            search.run(new Filter(), everything);
            assertEquals(COUNT, everything.total(Search.TRIPS));
        }
    }

    @Test
    void placesAreFoundOnTheMap() throws Exception {
        var zones = new Zones();
        assertEquals("{132}", zones.find("JFK").toString());
        assertEquals("{132}", zones.find("the JFK airport").toString());
        assertEquals("{1, 132, 138}", zones.find("airports").toString());
        assertEquals(6, zones.find("Staten Island").stream().filter(z -> z == 23 || z == 44 || z == 84 || z == 99 || z == 109 || z == 110).count());
        assertEquals("{236, 237}", zones.find("Upper East Side").toString());
        assertTrue(zones.find("Atlantis").isEmpty());
        assertEquals("staten island", zones.mentioned("Card payments in Staten Island"));
        assertNull(zones.mentioned("How long is a trip?"));
        for (int zone = 1; zone < Trips.ZONES; zone++) {
            assertTrue(zones.find("=" + zones.name(zone)).get(zone), zones.name(zone));
        }
    }

    @Test
    void nothingIsMadeUp() throws Exception {
        var zones = new Zones();
        var held = wish("{\"from\":[\"SoHo\"],\"days\":[\"Monday\"],\"fare\":[50,null],\"hours\":[3,4],\"paid\":\"cash\"}").held("Trips over 40 dollars from SoHo", zones);
        assertEquals(List.of("SoHo"), held.from());
        assertNull(held.days());
        assertNull(held.fare());
        assertNull(held.hours());
        assertNull(held.paid());
        assertEquals(List.of(16.0, 19.0), wish("{\"hours\":[16,19]}").held("How fast are taxis at rush hour?", zones).hours());
        assertEquals(List.of(4.0, 5.0), wish("{\"hours\":[22,5]}").held("Where can I find a taxi at 4 am?", zones).hours());
        assertEquals(List.of(19.0, 21.0), wish("{}").held("Trips between 7 and 9 pm", zones).hours());
        assertEquals(List.of("Tribeca".toLowerCase()), wish("{}").held("Tips in Tribeca", zones).from());
        assertTrue(Guide.honest("It was 1,234 trips, 20.5% of them late.", "1,234 trips; 20.5%", ""));
        assertFalse(Guide.honest("It was 1,235 trips.", "1,234 trips", ""));
    }

    @Test
    void theNightBelongsToTheDayBefore() throws Exception {
        var zones = new Zones();
        int fridayLate = 4 * 24 + 23;
        int saturdayEarly = 5 * 24 + 2;
        int fridayEarly = 4 * 24 + 2;
        var one = Trips.of(YearMonth.of(2025, 7), new int[] {place(fridayLate), place(saturdayEarly), place(fridayEarly)}, new int[] {100 << 10 | 10, 100 << 10 | 10, 100 << 10 | 10}, new int[] {100 << 16, 100 << 16, 100 << 16});
        var answer = new Answer();
        try (var search = new Search(one)) {
            search.run(wish("{\"hours\":[22,5],\"days\":[\"Friday\"]}").check(zones).filter(), answer);
        }
        assertEquals(1, answer.hour(fridayLate));
        assertEquals(1, answer.hour(saturdayEarly));
        assertEquals(0, answer.hour(fridayEarly));
    }

    private static int place(int hour) {
        return 5 << 23 | 6 << 14 | hour << 6 | 1 << 3 | 1;
    }
}
