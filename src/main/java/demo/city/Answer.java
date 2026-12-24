package demo.city;

/** What the search found, over all months. */
final class Answer {

    final long[] tally = new long[Search.TALLY];
    final long[] flows = new long[Trips.ZONES * Trips.ZONES];
    long looked;

    long of(int kind, int zone) {
        return tally[kind * Trips.ZONES + zone];
    }

    long total(int kind) {
        long sum = 0;
        for (int zone = 0; zone < Trips.ZONES; zone++) {
            sum += of(kind, zone);
        }
        return sum;
    }

    long hour(int weekHour) {
        return tally[Search.KINDS * Trips.ZONES + weekHour];
    }
}
