package demo.city;

import java.util.Arrays;
import java.util.function.IntPredicate;

import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Which trips are wanted, as the kernel reads it: rows of bits, then pairs of limits. */
final class Filter {

    static final int FROM = 0; // 264 bits
    static final int TO = 9;
    static final int HOURS = 18; // 168 bits, from Monday at midnight
    static final int DAYS = 24; // 384 bits, from the first day
    static final int PEOPLE = 36; // 8 bits
    static final int PAID = 37;
    static final int MILES = 38; // least and most, in units of 1/100
    static final int MINUTES = 40;
    static final int FARE = 42; // in units of 10 cents
    static final int TIP = 44;
    static final int TIP_PERCENT = 46;
    static final int SIDE = 48; // 0: where trips start, 1: where they end
    static final int SIZE = 49;

    private final int[] numbers = new int[SIZE];

    Filter() {
        Arrays.fill(numbers, 0, MILES, -1); // everything
        for (int pair = MILES; pair < SIDE; pair += 2) {
            numbers[pair + 1] = Integer.MAX_VALUE;
        }
    }

    Filter only(int row, IntPredicate wanted) {
        int end = switch (row) {
            case FROM -> TO;
            case TO -> HOURS;
            case HOURS -> DAYS;
            case DAYS -> PEOPLE;
            default -> row + 1;
        };
        for (int bit = 0; bit < (end - row) * 32; bit++) {
            if (!wanted.test(bit)) {
                numbers[row + bit / 32] &= ~(1 << bit % 32);
            }
        }
        return this;
    }

    Filter between(int pair, double least, double most) {
        numbers[pair] = (int) Math.max(numbers[pair], Math.ceil(least));
        numbers[pair + 1] = (int) Math.min(numbers[pair + 1], Math.floor(most));
        return this;
    }

    Filter side(boolean arriving) {
        numbers[SIDE] = arriving ? 1 : 0;
        return this;
    }

    boolean arriving() {
        return numbers[SIDE] == 1;
    }

    void copyTo(IntArray array) {
        for (int i = 0; i < SIZE; i++) {
            array.set(i, numbers[i]);
        }
    }
}
