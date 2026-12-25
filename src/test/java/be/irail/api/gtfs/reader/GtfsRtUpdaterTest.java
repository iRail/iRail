package be.irail.api.gtfs.reader;

import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.dao.GtfsRtInMemoryDao;
import be.irail.api.gtfs.reader.models.Stop;
import be.irail.api.gtfs.reader.models.GtfsRtUpdate;
import com.google.transit.realtime.GtfsRealtime.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GtfsRtUpdaterTest {
    private static final String TRIP = "gt:nmbssncb:88____:007:IC5130:T123";
    private static final String PLATFORM = "gs:nmbssncb:8814001_3";
    private static final String PARENT = "gs:nmbssncb:S8814001";
    private final GtfsInMemoryDao previousStaticDao = GtfsInMemoryDao.getInstance();

    @AfterEach
    void resetDaos() {
        GtfsInMemoryDao.setInstance(previousStaticDao);
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of());
        GtfsRtInMemoryDao.getInstance().updateCanceledTrips(Set.of());
    }

    @Test
    void joinsBmcStopUpdatesToNamespacedStaticStopsAndPreservesTripIds() {
        GtfsInMemoryDao.setInstance(new GtfsInMemoryDao(new GtfsReader.GtfsData(
                null, List.of(), List.of(), List.of(), List.of(
                new Stop(PLATFORM, null, "Bruxelles-Midi", null, 50.8, 4.3,
                        null, null, 0, PARENT, null, 0, null, "3", Map.of())),
                List.of(), List.of())));
        GtfsRtReader reader = mock(GtfsRtReader.class);
        when(reader.readTripUpdates()).thenReturn(feed(TripUpdate.newBuilder()
                .setTrip(TripDescriptor.newBuilder().setTripId(TRIP).setStartDate("20261208"))
                .addStopTimeUpdate(TripUpdate.StopTimeUpdate.newBuilder()
                        .setStopId(PLATFORM)
                        .setArrival(TripUpdate.StopTimeEvent.newBuilder().setDelay(60))
                        .setDeparture(TripUpdate.StopTimeEvent.newBuilder().setDelay(120)))));

        new GtfsRtUpdater(reader).update();

        GtfsRtUpdate update = GtfsRtInMemoryDao.getInstance().getUpdatesByTripId(TRIP, LocalDate.of(2026, 12, 8)).get(PLATFORM);
        assertNotNull(update);
        assertEquals(LocalDate.of(2026, 12, 8), update.startDate());
        assertEquals(PARENT, update.parentStopId());
        assertEquals(60, update.arrivalDelay());
        assertEquals(120, update.departureDelay());
        assertSame(update, GtfsRtInMemoryDao.getInstance().getUpdatesByHafasStopId("8814001").get(new DatedTripId(TRIP, LocalDate.of(2026, 12, 8))));
    }

    @Test
    void preservesBmcTripIdentityForCancellationAndClearsItOnTheNextSnapshot() {
        GtfsInMemoryDao.setInstance(new GtfsInMemoryDao(new GtfsReader.GtfsData(
                null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of())));
        GtfsRtReader reader = mock(GtfsRtReader.class);
        when(reader.readTripUpdates()).thenReturn(feed(TripUpdate.newBuilder()
                .setTrip(TripDescriptor.newBuilder().setTripId(TRIP).setStartDate("20261208")
                        .setScheduleRelationship(TripDescriptor.ScheduleRelationship.CANCELED))),
                FeedMessage.newBuilder().setHeader(header()).build());
        GtfsRtUpdater updater = new GtfsRtUpdater(reader);

        updater.update();
        assertTrue(GtfsRtInMemoryDao.getInstance().isCanceled(TRIP, LocalDate.of(2026, 12, 8)));
        assertFalse(GtfsRtInMemoryDao.getInstance().isCanceled(TRIP, LocalDate.of(2026, 12, 9)));

        updater.update();
        assertFalse(GtfsRtInMemoryDao.getInstance().isCanceled(TRIP, LocalDate.of(2026, 12, 8)));
    }

    private static FeedHeader.Builder header() {
        return FeedHeader.newBuilder().setGtfsRealtimeVersion("2.0").setTimestamp(1_797_000_000L);
    }

    private static FeedMessage feed(TripUpdate.Builder trip) {
        return FeedMessage.newBuilder().setHeader(header())
                .addEntity(FeedEntity.newBuilder().setId("bmc-trip").setTripUpdate(trip)).build();
    }
}
