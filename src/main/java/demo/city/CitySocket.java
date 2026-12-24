package demo.city;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

/** Questions in; the filter, the map and the words out, each as soon as it is there. */
@WebSocket(path = "/city")
public class CitySocket {

    private static final int FLOWS = 420;

    @Inject
    City city;

    @Inject
    Guide guide;

    @Inject
    Translator translator;

    @OnTextMessage
    @RunOnVirtualThread
    void ask(String question, WebSocketConnection page) {
        try {
            if (question.isBlank()) { // everything, without the language model
                answer(new Wish.Checked(new Filter(), "trips", Map.of(), List.of()), page);
                return;
            }
            String text = question.length() > 300 && !question.startsWith("{") ? question.substring(0, 300) : question;
            long start = System.nanoTime();
            var understood = guide.understand(text);
            send(page, "filter", Map.of("words", understood.checked().words(), "unknown", understood.checked().unknown(), "json", understood.json(), "millis", (System.nanoTime() - start) / 1e6));
            var found = answer(understood.checked(), page);
            tell(text.startsWith("{") ? "What about these trips?" : text, guide.facts(understood.checked(), found), page);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Logger.getLogger("City").warnf("no answer to \"%s\": %s", question, e.getMessage());
            send(page, "problem", Map.of("text", "I did not understand that. Try to say it in another way."));
        }
    }

    private City.Found answer(Wish.Checked wish, WebSocketConnection page) throws InterruptedException {
        var found = city.search(wish.filter());
        var answer = found.answer();
        var message = new LinkedHashMap<String, Object>();
        message.put("show", wish.show());
        message.put("title", Guide.title(wish.show()));
        message.put("arriving", wish.filter().arriving());
        message.put("looked", answer.looked);
        message.put("trips", answer.total(Search.TRIPS));
        message.put("millis", found.millis());
        message.put("months", found.months());
        message.put("overall", Guide.say(wish.show(), answer.total(Search.TRIPS) == 0 ? 0 : Guide.overall(answer, wish.show())));
        message.put("values", IntStream.range(0, Trips.ZONES).mapToDouble(zone -> Guide.value(answer, wish.show(), zone)).map(v -> Double.isNaN(v) ? -1 : v).toArray());
        message.put("counts", IntStream.range(0, Trips.ZONES).mapToLong(zone -> answer.of(Search.TRIPS, zone)).toArray());
        message.put("best", guide.best(answer, wish.show(), 6, false).stream().map(zone -> Map.of("zone", zone, "text", Guide.say(wish.show(), Guide.value(answer, wish.show(), zone)))).toList());
        message.put("hours", IntStream.range(0, Search.HOURS).mapToLong(answer::hour).toArray());
        var pairs = new ArrayList<Integer>();
        for (int i = 0; i < answer.flows.length; i++) {
            if (answer.flows[i] > 0 && i / Trips.ZONES != i % Trips.ZONES) {
                pairs.add(i);
            }
        }
        pairs.sort(Comparator.comparingLong((Integer i) -> answer.flows[i]).reversed());
        message.put("flows", pairs.stream().limit(FLOWS).flatMap(i -> java.util.stream.Stream.of(i / Trips.ZONES, i % Trips.ZONES, answer.flows[i])).toList());
        send(page, "answer", message);
        return found;
    }

    /** The language model says it in words. A sentence with a number that is not in the facts is not shown. */
    private void tell(String question, String facts, WebSocketConnection page) {
        long start = System.nanoTime();
        String text = translator.tell(question, facts).collect().with(java.util.stream.Collectors.joining()).await().indefinitely().strip();
        boolean honest = Guide.honest(text, facts, question);
        send(page, "words", Map.of("text", honest ? text : facts, "honest", honest, "millis", (System.nanoTime() - start) / 1e6));
    }

    private static void send(WebSocketConnection page, String kind, Map<String, ?> content) {
        var message = new LinkedHashMap<String, Object>(content);
        message.put("kind", kind);
        page.sendTextAndAwait(message);
    }
}
