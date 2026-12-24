package demo.city;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;

import dev.hardwood.InputFile;
import dev.hardwood.reader.ColumnReader;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.schema.ColumnProjection;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** The taxi trips of one month, three numbers of 32 bits each. */
final class Trips {

    static final int ZONES = 264; // 1 to 263; 0 is not used
    static final LocalDate FIRST_DAY = LocalDate.of(2025, 7, 1);

    final YearMonth month;
    final int count;
    // tag::trips[]
    /** 9 bits: from zone, 9: to zone, 8: hour of the week, 3: passengers, 3: how it was paid. */
    final IntArray places;
    /** 9 bits: day, 13: miles / 100, 10: minutes. */
    final IntArray way;
    /** 16 bits: fare, 16: tip, in units of 10 cents. */
    final IntArray money;
    // end::trips[]

    private Trips(YearMonth month, int count, IntArray places, IntArray way, IntArray money) {
        this.month = month;
        this.count = count;
        this.places = places;
        this.way = way;
        this.money = money;
    }

    /** Reads the city's Parquet file. Trips that cannot be true are left out. */
    static Trips read(Path file, YearMonth month) throws IOException {
        long from = month.atDay(1).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        long to = month.plusMonths(1).atDay(1).atStartOfDay().toEpochSecond(ZoneOffset.UTC);
        int firstDay = (int) (month.atDay(1).toEpochDay() - FIRST_DAY.toEpochDay());
        int monday = month.atDay(1).getDayOfWeek().getValue() - 1;
        try (var reader = ParquetFileReader.open(InputFile.of(file))) {
            int most = Math.toIntExact(reader.getFileMetaData().numRows());
            var places = new int[most];
            var way = new int[most];
            var money = new int[most];
            int n = 0;
            try (var columns = reader.columnReaders(ColumnProjection.columns("tpep_pickup_datetime", "tpep_dropoff_datetime", "passenger_count", "trip_distance",
                    "PULocationID", "DOLocationID", "payment_type", "fare_amount", "tip_amount"))) {
                while (columns.nextBatch()) {
                    int rows = columns.getRecordCount();
                    long[] begin = columns.getColumnReader("tpep_pickup_datetime").getLongs();
                    long[] end = columns.getColumnReader("tpep_dropoff_datetime").getLongs();
                    double[] miles = columns.getColumnReader("trip_distance").getDoubles();
                    double[] fare = columns.getColumnReader("fare_amount").getDoubles();
                    double[] tip = columns.getColumnReader("tip_amount").getDoubles();
                    long[] people = whole(columns.getColumnReader("passenger_count"), rows);
                    long[] pickup = whole(columns.getColumnReader("PULocationID"), rows);
                    long[] dropoff = whole(columns.getColumnReader("DOLocationID"), rows);
                    long[] paid = whole(columns.getColumnReader("payment_type"), rows);
                    for (int i = 0; i < rows; i++) {
                        long second = Math.floorDiv(begin[i], 1_000_000L);
                        long minutes = Math.floorDiv(end[i], 1_000_000L) / 60 - second / 60;
                        boolean real = second >= from && second < to && minutes >= 1 && minutes < 300 && miles[i] >= 0.1 && miles[i] < 80 && fare[i] >= 1 && fare[i] < 1000 && tip[i] >= 0
                                && tip[i] < 1000 && miles[i] < 1.5 * minutes + 1 && pickup[i] >= 1 && pickup[i] < ZONES && dropoff[i] >= 1 && dropoff[i] < ZONES;
                        if (!real) {
                            continue;
                        }
                        int hour = (int) ((second - from) / 3600);
                        int weekHour = (monday + hour / 24) % 7 * 24 + hour % 24;
                        places[n] = (int) pickup[i] << 23 | (int) dropoff[i] << 14 | weekHour << 6 | (int) Math.clamp(people[i], 0, 7) << 3 | (int) Math.clamp(paid[i], 0, 7);
                        way[n] = firstDay + hour / 24 << 23 | (int) Math.round(miles[i] * 100) << 10 | (int) minutes;
                        money[n] = (int) Math.round(fare[i] * 10) << 16 | (int) Math.round(tip[i] * 10);
                        n++;
                    }
                }
            }
            return new Trips(month, n, array(places, n), array(way, n), array(money, n));
        }
    }

    /** Whole numbers come in different widths, and from some files as fractions; what is missing counts as 0. */
    private static long[] whole(ColumnReader column, int rows) {
        var result = new long[rows];
        var there = column.getLeafValidity();
        switch (column.getColumnSchema().type()) {
            case INT32 -> {
                int[] values = column.getInts();
                for (int i = 0; i < rows; i++) {
                    result[i] = there.isNull(i) ? 0 : values[i];
                }
            }
            case INT64 -> {
                long[] values = column.getLongs();
                for (int i = 0; i < rows; i++) {
                    result[i] = there.isNull(i) ? 0 : values[i];
                }
            }
            default -> {
                double[] values = column.getDoubles();
                for (int i = 0; i < rows; i++) {
                    result[i] = there.isNull(i) ? 0 : (long) values[i];
                }
            }
        }
        return result;
    }

    private static IntArray array(int[] values, int count) {
        var array = new IntArray(count);
        java.lang.foreign.MemorySegment.copy(values, 0, array.getSegment(), java.lang.foreign.ValueLayout.JAVA_INT, 0, count);
        return array;
    }

    static Trips of(YearMonth month, int[] places, int[] way, int[] money) {
        return new Trips(month, places.length, array(places, places.length), array(way, places.length), array(money, places.length));
    }
}
