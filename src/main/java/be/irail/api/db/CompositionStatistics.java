package be.irail.api.db;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.List;
import java.util.Set;

/**
 * Passenger-carriage counts observed on comparable service days.
 */
public record CompositionStatistics(int sampleCount, int p10, double median, int p90) {
    private static final Set<MonthDay> FIXED_HOLIDAYS = Set.of(
            MonthDay.of(1, 1), MonthDay.of(5, 1), MonthDay.of(7, 21), MonthDay.of(8, 15),
            MonthDay.of(11, 1), MonthDay.of(11, 11), MonthDay.of(12, 25));

    static CompositionStatistics fromCounts(List<Integer> counts) {
        var sorted = counts.stream().sorted().toList();
        int size = sorted.size();
        double median = (sorted.get((size - 1) / 2) + sorted.get(size / 2)) / 2.0;
        return new CompositionStatistics(size, nearestRank(sorted, 0.10), median, nearestRank(sorted, 0.90));
    }

    static boolean includes(LocalDate serviceDate, LocalDate cutoff, LocalDate sampleDate) {
        return !sampleDate.isBefore(cutoff.minusWeeks(8)) && sampleDate.isBefore(cutoff)
                && dayGroup(serviceDate) == dayGroup(sampleDate) && !isHoliday(sampleDate);
    }

    private static int dayGroup(LocalDate date) {
        return Math.max(4, date.getDayOfWeek().getValue());
    }

    static boolean isHoliday(LocalDate date) {
        if (FIXED_HOLIDAYS.contains(MonthDay.from(date))) {
            return true;
        }
        long daysFromEaster = date.toEpochDay() - easterSunday(date.getYear()).toEpochDay();
        return daysFromEaster == 1 || daysFromEaster == 39 || daysFromEaster == 50;
    }

    private static int nearestRank(List<Integer> sorted, double percentile) {
        return sorted.get((int) Math.ceil(percentile * sorted.size()) - 1);
    }

    private static LocalDate easterSunday(int year) {
        // Gregorian computus (Meeus/Jones/Butcher).
        int cycle = year % 19;
        int century = year / 100;
        int yearInCentury = year % 100;
        int leapCorrection = century - century / 4;
        int moonCorrection = (century - (century + 8) / 25 + 1) / 3;
        int paschalMoon = (19 * cycle + leapCorrection - moonCorrection + 15) % 30;
        int weekdayCorrection = (32 + 2 * (century % 4) + 2 * (yearInCentury / 4)
                - paschalMoon - yearInCentury % 4) % 7;
        int exception = (cycle + 11 * paschalMoon + 22 * weekdayCorrection) / 451;
        int date = paschalMoon + weekdayCorrection - 7 * exception + 114;
        return LocalDate.of(year, date / 31, date % 31 + 1);
    }
}
