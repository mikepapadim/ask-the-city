package demo.city;

import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** The trips of one month on the GPU, ready to be searched. Nothing is sorted and nothing is counted in advance. */
final class Search implements AutoCloseable {

    // what is counted for each zone, on the side that the question is about
    static final int TRIPS = 0;
    static final int FARE = 1; // in units of 10 cents
    static final int TIP = 2;
    static final int MILES = 3; // in units of 1/10
    static final int MINUTES = 4;
    static final int OTHER_SIDE = 5; // trips by the zone at the other end
    static final int KINDS = 6;
    static final int HOURS = 168;
    static final int TALLY = KINDS * Trips.ZONES + HOURS;
    private static final int COPIES = 32; // neighbours count in different places, or they would wait for each other
    private static final int GROUP = 128;

    // tag::search[]
    /** A TornadoVM kernel in plain Java: one GPU thread looks at one trip. */
    static void search(KernelContext gpu, IntArray places, IntArray way, IntArray money, IntArray filter, IntArray tally, IntArray flows, int trips) {
        int i = gpu.globalIdx;
        if (i >= trips) {
            return;
        }
        int a = places.get(i);
        int from = a >>> 23;
        int to = a >>> 14 & 511;
        int hour = a >>> 6 & 255;
        int b = way.get(i);
        int day = b >>> 23;
        int miles = b >>> 10 & 8191;
        int minutes = b & 1023;
        int c = money.get(i);
        int fare = c >>> 16;
        int tip = c & 65535;
        boolean wanted = has(filter, Filter.FROM, from) && has(filter, Filter.TO, to) && has(filter, Filter.HOURS, hour) && has(filter, Filter.DAYS, day)
                && has(filter, Filter.PEOPLE, a >>> 3 & 7) && has(filter, Filter.PAID, a & 7)
                && between(filter, Filter.MILES, miles) && between(filter, Filter.MINUTES, minutes) && between(filter, Filter.FARE, fare)
                && between(filter, Filter.TIP, tip) && between(filter, Filter.TIP_PERCENT, tip * 100 / fare);
        if (wanted) {
            boolean arriving = filter.get(Filter.SIDE) != 0;
            int zone = arriving ? to : from;
            int copy = i % COPIES * TALLY;
            gpu.atomicAdd(tally, copy + zone, 1);
            gpu.atomicAdd(tally, copy + FARE * Trips.ZONES + zone, fare);
            gpu.atomicAdd(tally, copy + TIP * Trips.ZONES + zone, tip);
            gpu.atomicAdd(tally, copy + MILES * Trips.ZONES + zone, (miles + 5) / 10);
            gpu.atomicAdd(tally, copy + MINUTES * Trips.ZONES + zone, minutes);
            gpu.atomicAdd(tally, copy + OTHER_SIDE * Trips.ZONES + (arriving ? from : to), 1);
            gpu.atomicAdd(tally, copy + KINDS * Trips.ZONES + hour, 1);
            gpu.atomicAdd(flows, from * Trips.ZONES + to, 1);
        }
    }

    /** Is this bit set? A list of zones, hours or days is a row of bits. */
    private static boolean has(IntArray filter, int at, int bit) {
        return (filter.get(at + (bit >> 5)) >>> (bit & 31) & 1) != 0;
    }

    private static boolean between(IntArray filter, int at, int value) {
        return value >= filter.get(at) && value <= filter.get(at + 1);
    }

    static void clear(KernelContext gpu, IntArray tally, IntArray flows, int tallies, int pairs) {
        int i = gpu.globalIdx;
        if (i < tallies) {
            tally.set(i, 0);
        }
        if (i < pairs) {
            flows.set(i, 0);
        }
    }
    // end::search[]

    /** Adds the copies up, so that less has to travel back. */
    static void sum(KernelContext gpu, IntArray tally, IntArray result, int tallies) {
        int i = gpu.globalIdx;
        if (i < tallies) {
            int sum = 0;
            for (int copy = 0; copy < COPIES; copy++) {
                sum += tally.get(copy * tallies + i);
            }
            result.set(i, sum);
        }
    }

    final Trips trips;
    private final IntArray filter = new IntArray(Filter.SIZE);
    private final IntArray tally = new IntArray(COPIES * TALLY);
    private final IntArray flows = new IntArray(Trips.ZONES * Trips.ZONES);
    private final IntArray result = new IntArray(TALLY);
    private final TornadoExecutionPlan plan;

    Search(Trips trips) {
        this.trips = trips;
        var gpu = new KernelContext();
        var graph = new TaskGraph("month")
                .transferToDevice(DataTransferMode.FIRST_EXECUTION, trips.places, trips.way, trips.money, tally, flows)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, filter)
                .task("clear", Search::clear, gpu, tally, flows, tally.getSize(), flows.getSize())
                .task("search", Search::search, gpu, trips.places, trips.way, trips.money, filter, tally, flows, trips.count)
                .task("sum", Search::sum, gpu, tally, result, TALLY)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, result, flows);
        var grids = new GridScheduler();
        grids.addWorkerGrid("month.clear", grid(Math.max(tally.getSize(), flows.getSize())));
        grids.addWorkerGrid("month.search", grid(trips.count));
        grids.addWorkerGrid("month.sum", grid(TALLY));
        plan = new TornadoExecutionPlan(graph.snapshot()).withGridScheduler(grids);
    }

    private static WorkerGrid1D grid(int threads) {
        var grid = new WorkerGrid1D((threads + GROUP - 1) / GROUP * GROUP);
        grid.setLocalWork(GROUP, 1, 1);
        return grid;
    }

    /** Adds what this month knows to the answer. */
    void run(Filter wanted, Answer answer) {
        wanted.copyTo(filter);
        plan.execute();
        for (int i = 0; i < TALLY; i++) {
            answer.tally[i] += result.get(i);
        }
        for (int i = 0; i < answer.flows.length; i++) {
            answer.flows[i] += flows.get(i);
        }
        answer.looked += trips.count;
    }

    /** The same, in plain Java, for the tests. */
    void check(Filter wanted, Answer answer) {
        wanted.copyTo(filter);
        for (int i = 0; i < trips.count; i++) {
            int a = trips.places.get(i);
            int b = trips.way.get(i);
            int c = trips.money.get(i);
            int from = a >>> 23;
            int to = a >>> 14 & 511;
            int hour = a >>> 6 & 255;
            int fare = c >>> 16;
            int tip = c & 65535;
            if (has(filter, Filter.FROM, from) && has(filter, Filter.TO, to) && has(filter, Filter.HOURS, hour) && has(filter, Filter.DAYS, b >>> 23)
                    && has(filter, Filter.PEOPLE, a >>> 3 & 7) && has(filter, Filter.PAID, a & 7) && between(filter, Filter.MILES, b >>> 10 & 8191)
                    && between(filter, Filter.MINUTES, b & 1023) && between(filter, Filter.FARE, fare) && between(filter, Filter.TIP, tip)
                    && between(filter, Filter.TIP_PERCENT, tip * 100 / fare)) {
                boolean arriving = filter.get(Filter.SIDE) != 0;
                int zone = arriving ? to : from;
                answer.tally[zone]++;
                answer.tally[FARE * Trips.ZONES + zone] += fare;
                answer.tally[TIP * Trips.ZONES + zone] += tip;
                answer.tally[MILES * Trips.ZONES + zone] += ((b >>> 10 & 8191) + 5) / 10;
                answer.tally[MINUTES * Trips.ZONES + zone] += b & 1023;
                answer.tally[OTHER_SIDE * Trips.ZONES + (arriving ? from : to)]++;
                answer.tally[KINDS * Trips.ZONES + hour]++;
                answer.flows[from * Trips.ZONES + to]++;
            }
        }
        answer.looked += trips.count;
    }

    @Override
    public void close() throws Exception {
        plan.freeDeviceMemory();
        plan.close();
    }
}
