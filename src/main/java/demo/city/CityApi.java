package demo.city;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

@Path("/api")
public class CityApi {

    public record Server(String version, int java, long pid, long startMillis, long gpuMillis, boolean aotCache) {
    }

    private static volatile long startMillis;

    @Inject
    City city;

    @Inject
    Guide guide;

    @ConfigProperty(name = "quarkus.http.port")
    int port;

    void started(@Observes StartupEvent event) {
        startMillis = Start.millis();
        var log = Logger.getLogger("Quarkus");
        log.infof("Quarkus %s is running on Java %d, started in %d ms", server().version(), server().java(), startMillis);
        log.infof("open http://localhost:%d", port);
    }

    @GET
    @Path("/server")
    public Server server() {
        return new Server(Quarkus.class.getPackage().getImplementationVersion(), Runtime.version().feature(), ProcessHandle.current().pid(), startMillis, city.gpuMillis(), Start.AOT_CACHE);
    }

    @GET
    @Path("/status")
    public City.Status status() {
        return city.status();
    }

    /** What the language model makes of a question; the search does not run. */
    @GET
    @Path("/understand")
    @Blocking
    public Map<String, Object> understand(@QueryParam("q") String question) throws IOException {
        var understood = guide.understand(question);
        return Map.of("json", understood.json(), "words", understood.checked().words(), "unknown", understood.checked().unknown(), "show", understood.checked().show());
    }

    /** The code that the page shows. */
    @GET
    @Path("/code")
    public Map<String, String> code() throws IOException {
        return Map.of("search", source("Search", "search"), "translator", source("Translator", "translator"), "wish", source("Wish", "wish"));
    }

    /** The part of a source file between two marks. */
    private static String source(String file, String part) throws IOException {
        try (var in = CityApi.class.getResourceAsStream("/code/" + file + ".java")) {
            String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            source = source.substring(source.indexOf('\n', source.indexOf("// tag::" + part)) + 1, source.indexOf("// end::" + part));
            return source.stripTrailing().stripIndent();
        }
    }
}
