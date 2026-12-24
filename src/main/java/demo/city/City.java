package demo.city;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** A year of trips. Months arrive one after the other, and can be searched as soon as they are there. */
@ApplicationScoped
public class City {

    private static final Logger LOG = Logger.getLogger("City");
    private static final String FROM = "https://d37ci6vzurychx.cloudfront.net/trip-data/yellow_tripdata_%s.parquet";

    /** @param months that can be searched @param loading part of the next month that is here, from 0 to 1 */
    public record Status(int months, int wanted, long trips, double loading, String problem) {
    }

    /** @param millis for all months, copies included */
    record Found(Answer answer, double millis, int months) {
    }

    @ConfigProperty(name = "city.months", defaultValue = "12")
    int wanted;

    private final Zones zones;
    private final List<Search> months = new ArrayList<>(); // belongs to the GPU thread
    private final ExecutorService gpu = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("search").daemon().factory());
    private volatile Status status = new Status(0, 0, 0, 0, "");
    private volatile long gpuMillis;

    City() throws IOException {
        zones = new Zones();
    }

    void start(@Observes StartupEvent event) {
        Thread.ofPlatform().name("months").daemon().start(this::load);
    }

    void stop(@Observes ShutdownEvent event) throws InterruptedException {
        gpu.submit(() -> {
            for (var month : months) {
                month.close();
            }
            return null;
        });
        gpu.shutdown();
        gpu.awaitTermination(3, TimeUnit.SECONDS);
    }

    private void load() {
        int all = Math.clamp(wanted, 1, 12);
        var last = YearMonth.from(Trips.FIRST_DAY).plusMonths(11);
        try {
            for (int i = 0; i < all; i++) {
                var month = last.minusMonths(i);
                status = new Status(status.months, all, status.trips, 0, "");
                var trips = Trips.read(download(month), month);
                gpu.submit(() -> {
                    var search = new Search(trips);
                    search.run(new Filter(), new Answer()); // copies the month to the GPU, where it stays
                    months.add(search);
                    if (gpuMillis == 0) {
                        gpuMillis = Start.millis();
                    }
                }).get();
                status = new Status(status.months + 1, all, status.trips + trips.count, 1, "");
                LOG.infof("%s: %,d trips are on the GPU", month, trips.count);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) { // TornadoVM reports a missing GPU as an Error
            LOG.error("the trips did not load", e);
            status = new Status(status.months, all, status.trips, 0, String.valueOf(e.getMessage()));
        }
    }

    private Path download(YearMonth month) throws IOException, InterruptedException {
        var folder = Path.of(System.getenv().getOrDefault("TRIPS_FOLDER", Path.of(System.getProperty("user.home"), ".cache", "ask-the-city").toString()));
        var file = folder.resolve("yellow-" + month + ".parquet");
        if (Files.exists(file)) {
            return file;
        }
        Files.createDirectories(folder);
        var part = folder.resolve("yellow-" + month + ".part");
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(HttpRequest.newBuilder(URI.create(FROM.formatted(month))).build(), HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw new IOException("the trips of " + month + " could not be downloaded: HTTP " + response.statusCode());
            }
            long size = response.headers().firstValueAsLong("content-length").orElse(70_000_000);
            long have = 0;
            try (var in = response.body(); var out = Files.newOutputStream(part)) {
                var buffer = new byte[1 << 16];
                for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                    out.write(buffer, 0, n);
                    have += n;
                    status = new Status(status.months, status.wanted, status.trips, (double) have / size, "");
                }
            }
            if (have != size) {
                throw new IOException("the download of " + month + " is not complete; start again");
            }
        }
        return Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
    }

    Found search(Filter filter) throws InterruptedException {
        try {
            return gpu.submit(() -> {
                var answer = new Answer();
                long start = System.nanoTime();
                for (var month : months) {
                    month.run(filter, answer);
                }
                return new Found(answer, (System.nanoTime() - start) / 1e6, months.size());
            }).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    Zones zones() {
        return zones;
    }

    Status status() {
        return status;
    }

    long gpuMillis() {
        return gpuMillis;
    }
}
