package be.irail.api.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VehicleJourneyCallsTest {
    private static final String A = "008821006";
    private static final String B = "008814001";
    private static final String C = "008892007";
    private static final LocalDateTime TIME = LocalDateTime.of(2026, 11, 21, 12, 0);

    @Test
    void atAFormationChangeArrivalsAndDeparturesSeeDifferentSegments() {
        var journeyCalls = new VehicleJourneyCalls(List.of(
                new VehicleJourneyCalls.Call(A, null, TIME),
                new VehicleJourneyCalls.Call(B, TIME.plusMinutes(10), TIME.plusMinutes(12)),
                new VehicleJourneyCalls.Call(C, TIME.plusMinutes(30), null)));
        var incoming = journeyCalls.segment(A, B);
        var outgoing = journeyCalls.segment(B, C);

        var arrival = journeyCalls.board(B, TIME.plusMinutes(10), true);
        assertTrue(arrival.range().overlaps(incoming));
        assertFalse(arrival.range().overlaps(outgoing));
        assertEquals(TIME, arrival.departure());

        var departure = journeyCalls.board(B, TIME.plusMinutes(12), false);
        assertFalse(departure.range().overlaps(incoming));
        assertTrue(departure.range().overlaps(outgoing));

        var ride = journeyCalls.ride(A, C, TIME, TIME.plusMinutes(30));
        assertTrue(ride.overlaps(incoming));
        assertTrue(ride.overlaps(outgoing));
    }

    @Test
    void doesNotGuessAtARepeatedSegmentEndpoint() {
        var journeyCalls = new VehicleJourneyCalls(List.of(
                new VehicleJourneyCalls.Call(A, null, TIME),
                new VehicleJourneyCalls.Call(B, TIME.plusMinutes(10), TIME.plusMinutes(12)),
                new VehicleJourneyCalls.Call(A, TIME.plusMinutes(20), TIME.plusMinutes(22)),
                new VehicleJourneyCalls.Call(C, TIME.plusMinutes(30), null)));
        assertNull(journeyCalls.segment(A, C));
        assertNotNull(journeyCalls.board(A, TIME.plusMinutes(22), false));
    }

}
