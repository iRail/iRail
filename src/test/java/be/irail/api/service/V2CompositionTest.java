package be.irail.api.service;

import be.irail.api.db.CompositionDao;
import be.irail.api.db.CompositionDao.SegmentKey;
import be.irail.api.db.CompositionStatistics;
import be.irail.api.db.Station;
import be.irail.api.dto.Vehicle;
import be.irail.api.dto.result.VehicleCompositionSearchResult;
import be.irail.api.dto.vehiclecomposition.RollingMaterialType;
import be.irail.api.dto.vehiclecomposition.TrainComposition;
import be.irail.api.dto.vehiclecomposition.TrainCompositionUnit;
import be.irail.api.exception.InternalProcessingException;
import be.irail.api.exception.notfound.CompositionNotFoundException;
import be.irail.api.exception.upstream.UpstreamRateLimitException;
import be.irail.api.riv.NmbsRivCompositionClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class V2CompositionTest {
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 21, 12, 0, 0, 0, BRUSSELS);
    private static final SegmentKey SEGMENT = new SegmentKey("008821006", "008814001");
    private static final CompositionStatistics BASELINE = new CompositionStatistics(4, 6, 7, 10);
    private final CompositionDao dao = mock(CompositionDao.class);
    private final NmbsRivCompositionClient client = mock(NmbsRivCompositionClient.class);
    private final V2Composition composition = new V2Composition(dao, client);

    @AfterEach
    void stopWorkers() {
        composition.close();
    }

    @Test
    void fetchesDifferentTrainsInParallelAndLooksUpEachDatedTrainOnce() throws Exception {
        var bothStarted = new CountDownLatch(2);
        when(client.getComposition(any())).thenAnswer(invocation -> {
            bothStarted.countDown();
            assertTrue(bothStarted.await(1, TimeUnit.SECONDS));
            return result(invocation.getArgument(0, Vehicle.class));
        });
        var result = composition.enrich(List.of(candidate(538, 1), candidate(538, 2), candidate(539, 1)), NOW);
        verify(client, times(2)).getComposition(any());
        assertEquals(2, result.size());
        assertTrue(result.values().stream().allMatch(data -> data.actual().size() == 1));
    }

    @Test
    void readsCachedDataOutsideTheWindowAndDoesNotFetchAnUncachedTrainOutsideIt() throws Exception {
        var cached = candidate(538, -1);
        when(client.getCachedComposition(cached.vehicle())).thenReturn(result(cached.vehicle()));
        var result = composition.enrich(List.of(cached, candidate(539, 9)), NOW);

        assertEquals(1, result.get(V2Composition.TrainKey.from(cached.vehicle())).actual().size());
        verify(client, never()).getComposition(any());
        assertTrue(V2Composition.inFetchWindow(NOW.plusHours(8).toLocalDateTime(), NOW));
        assertFalse(V2Composition.inFetchWindow(NOW.plusHours(8).plusNanos(1).toLocalDateTime(), NOW));
        assertFalse(V2Composition.inFetchWindow(NOW.minusNanos(1).toLocalDateTime(), NOW));
    }

    @Test
    void concurrentTimetableRequestsShareOneInFlightFetch() throws Exception {
        var started = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        when(client.getComposition(any())).thenAnswer(invocation -> {
            started.countDown();
            unblock.await();
            return result(invocation.getArgument(0, Vehicle.class));
        });

        try (var calls = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var first = calls.submit(() -> composition.enrich(List.of(candidate(538, 1)), NOW));
                assertTrue(started.await(1, TimeUnit.SECONDS));
                composition.enrich(List.of(candidate(538, 2)), NOW);
                assertEquals(1, first.get(2, TimeUnit.SECONDS).size());
                verify(client).getComposition(any());
            } finally {
                unblock.countDown();
            }
        }
    }

    @Test
    void returnsHistoryWhileACompositionRequestIsSlowOrRateLimited() throws Exception {
        var slow = candidate(538, 1);
        var limited = candidate(539, 1);
        var unblock = new CountDownLatch(1);
        when(dao.getStatistics(any(), any())).thenReturn(Map.of(SEGMENT, BASELINE));
        when(client.getComposition(slow.vehicle())).thenAnswer(invocation -> {
            unblock.await();
            return result(slow.vehicle());
        });
        when(client.getComposition(limited.vehicle())).thenThrow(new UpstreamRateLimitException());

        try {
            var result = composition.enrich(List.of(slow, limited), NOW);
            for (var data : result.values()) {
                var section = V2Composition.atBoundary(data, SEGMENT.fromStationId(), false).segments().getFirst();
                assertNull(section.units());
                assertEquals(BASELINE, section.statistics());
            }
            verify(client).getComposition(slow.vehicle());
            verify(client).getComposition(limited.vehicle());
        } finally {
            unblock.countDown();
        }
    }

    @Test
    void dedicatedLookupUsesARegularBaselineOrPropagatesTheUpstreamFailure() throws Exception {
        var train = candidate(538, 0).vehicle();
        when(client.getComposition(train)).thenThrow(new UpstreamRateLimitException());
        assertThrows(UpstreamRateLimitException.class, () -> composition.getComposition(train, NOW.toLocalDate()));

        when(dao.getStatistics(train, NOW.toLocalDate())).thenReturn(Map.of(SEGMENT, BASELINE));
        assertEquals(Map.of(SEGMENT, BASELINE), composition.getComposition(train, NOW.toLocalDate()).statistics());

        var invalid = candidate(539, 0).vehicle();
        when(client.getComposition(invalid)).thenThrow(new ExecutionException(new IllegalStateException()));
        assertThrows(InternalProcessingException.class, () -> composition.getComposition(invalid, NOW.toLocalDate()));

        var missing = candidate(540, 0).vehicle();
        when(client.getComposition(missing)).thenThrow(new CompositionNotFoundException(missing.getId(), NOW.toLocalDate()));
        assertThrows(CompositionNotFoundException.class, () -> composition.getComposition(missing, NOW.toLocalDate()));
    }

    private static V2Composition.Candidate candidate(int number, int hours) {
        var train = Vehicle.fromTypeAndNumber("IC", number, NOW.toLocalDate());
        return new V2Composition.Candidate(train, NOW.plusHours(hours).toLocalDateTime());
    }

    private static VehicleCompositionSearchResult result(Vehicle train) {
        var from = new Station("http://irail.be/stations/NMBS/" + SEGMENT.fromStationId(), "Antwerp", 4, 51);
        var to = new Station("http://irail.be/stations/NMBS/" + SEGMENT.toStationId(), "Brussels", 4, 50);
        var unit = new TrainCompositionUnit(new RollingMaterialType("M7", "M7B")).setSeatsSecondClass(64);
        return new VehicleCompositionSearchResult(train,
                List.of(new TrainComposition(train, from, to, "Planning", List.of(unit))));
    }
}
