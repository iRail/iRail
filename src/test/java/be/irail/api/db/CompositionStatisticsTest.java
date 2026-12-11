package be.irail.api.db;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CompositionStatisticsTest {
    @Test
    void computesNearestRankBoundsAndOrdinaryMedian() {
        assertEquals(new CompositionStatistics(10, 2, 6.5, 11),
                CompositionStatistics.fromCounts(List.of(12, 2, 6, 3, 4, 5, 7, 8, 9, 11)));
    }

    @Test
    void matchesOnlyRegularDaysInTheSameServiceGroupAndWindow() {
        LocalDate serviceDate = LocalDate.of(2026, 5, 18);
        LocalDate cutoff = LocalDate.of(2026, 5, 18);

        assertTrue(CompositionStatistics.includes(serviceDate, cutoff, LocalDate.of(2026, 3, 23)));
        assertFalse(CompositionStatistics.includes(serviceDate, cutoff, LocalDate.of(2026, 3, 19)));
        assertTrue(CompositionStatistics.includes(serviceDate, cutoff, LocalDate.of(2026, 5, 13)));
        assertFalse(CompositionStatistics.includes(serviceDate, cutoff, LocalDate.of(2026, 5, 14)));
        assertFalse(CompositionStatistics.includes(serviceDate, cutoff, LocalDate.of(2026, 5, 15)));
        assertFalse(CompositionStatistics.includes(serviceDate, cutoff, cutoff));
        assertTrue(CompositionStatistics.isHoliday(LocalDate.of(2026, 4, 6)));
        assertTrue(CompositionStatistics.isHoliday(LocalDate.of(2026, 5, 25)));
        assertTrue(CompositionStatistics.isHoliday(LocalDate.of(2026, 12, 25)));
    }
}
