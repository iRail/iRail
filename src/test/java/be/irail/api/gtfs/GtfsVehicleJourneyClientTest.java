package be.irail.api.gtfs;

import be.irail.api.db.OccupancyDao;
import be.irail.api.db.StationsDao;
import be.irail.api.dto.result.VehicleJourneySearchResult;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.dao.GtfsRtInMemoryDao;
import be.irail.api.gtfs.reader.GtfsReader;
import be.irail.api.gtfs.reader.models.CalendarDate;
import be.irail.api.gtfs.reader.models.GtfsRtUpdate;
import be.irail.api.gtfs.reader.models.PickupDropoffType;
import be.irail.api.gtfs.reader.models.Route;
import be.irail.api.gtfs.reader.models.Stop;
import be.irail.api.gtfs.reader.models.StopTime;
import be.irail.api.gtfs.reader.models.Trip;
import be.irail.api.riv.requests.VehicleJourneyRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class GtfsVehicleJourneyClientTest {
    private static final String TRIP_ID = "gt:nmbssncb:88____:007::8814001:8892007:2:1000:20261212";
    private static final String SERVICE_ID = "gc:nmbssncb:202612";
    private static final String ORIGIN_PLATFORM = "gs:nmbssncb:8814001_3";
    private static final String ORIGIN_OTHER_PLATFORM = "gs:nmbssncb:8814001_4";
    private static final String ORIGIN_WITHOUT_PLATFORM = "gs:nmbssncb:8814001";
    private static final String ORIGIN_PARENT = "gs:nmbssncb:S8814001";
    private static final String DESTINATION_PLATFORM = "gs:nmbssncb:8892007_1";
    private static final String DESTINATION_PARENT = "gs:nmbssncb:S8892007";

    private final GtfsInMemoryDao previousStaticDao = GtfsInMemoryDao.getInstance();
    private GtfsVehicleJourneyClient client;

    @BeforeEach
    void setUp() {
        GtfsInMemoryDao.setInstance(new GtfsInMemoryDao(new GtfsReader.GtfsData(
                null,
                List.of(),
                List.of(
                        new CalendarDate(SERVICE_ID, LocalDate.of(2026, 12, 8)),
                        new CalendarDate(SERVICE_ID, LocalDate.of(2026, 12, 9))
                ),
                List.of(new Route("route", "nmbs", "IC", "InterCity", null, 2)),
                List.of(
                        new Stop(ORIGIN_PLATFORM, null, "Bruxelles-Midi", null, 50.8, 4.3,
                                null, null, 0, ORIGIN_PARENT, null, 0, null, "3", Map.of()),
                        new Stop(ORIGIN_OTHER_PLATFORM, null, "Bruxelles-Midi", null, 50.8, 4.3,
                                null, null, 0, ORIGIN_PARENT, null, 0, null, "4", Map.of()),
                        new Stop(ORIGIN_WITHOUT_PLATFORM, null, "Bruxelles-Midi", null, 50.8, 4.3,
                                null, null, 0, ORIGIN_PARENT, null, 0, null, null, Map.of()),
                        new Stop(ORIGIN_PARENT, null, "Bruxelles-Midi", null, 50.8, 4.3,
                                null, null, 1, null, null, 0, null, null, Map.of()),
                        new Stop(DESTINATION_PLATFORM, null, "Antwerpen-Centraal", null, 51.2, 4.4,
                                null, null, 0, DESTINATION_PARENT, null, 0, null, "1", Map.of()),
                        new Stop(DESTINATION_PARENT, null, "Antwerpen-Centraal", null, 51.2, 4.4,
                                null, null, 1, null, null, 0, null, null, Map.of())
                ),
                List.of(
                        new StopTime(TRIP_ID, 10 * 3600, 10 * 3600, ORIGIN_PLATFORM, 1, null,
                                PickupDropoffType.SCHEDULED, PickupDropoffType.SCHEDULED),
                        new StopTime(TRIP_ID, 11 * 3600, 11 * 3600, DESTINATION_PLATFORM, 2, null,
                                PickupDropoffType.SCHEDULED, PickupDropoffType.SCHEDULED)
                ),
                List.of(new Trip(TRIP_ID, "route", SERVICE_ID, "Antwerpen-Centraal", 1234, 0, null))
        )));
        client = new GtfsVehicleJourneyClient(mock(StationsDao.class), mock(OccupancyDao.class));
    }

    @AfterEach
    void tearDown() {
        GtfsInMemoryDao.setInstance(previousStaticDao);
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of());
        GtfsRtInMemoryDao.getInstance().updateCanceledTrips(Set.of());
    }

    @Test
    void appliesADelayOnlyToTheServiceDayItWasReportedFor() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), 600)));

        VehicleJourneySearchResult onReportedDay = journeyOn(LocalDate.of(2026, 12, 8));
        VehicleJourneySearchResult onOtherDay = journeyOn(LocalDate.of(2026, 12, 9));

        assertEquals(600, onReportedDay.getDeparture(0).getDelay());
        assertEquals(0, onOtherDay.getDeparture(0).getDelay());
    }

    @Test
    void keepsTheUpdatesOfTwoRunsOfOneTripApart() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), 600),
                update(LocalDate.of(2026, 12, 9), 60)));

        assertEquals(600, journeyOn(LocalDate.of(2026, 12, 8)).getDeparture(0).getDelay());
        assertEquals(60, journeyOn(LocalDate.of(2026, 12, 9)).getDeparture(0).getDelay());
    }

    @Test
    void appliesAnUpdateForAnotherPlatformOfTheStation() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), ORIGIN_OTHER_PLATFORM, 600, false)));

        VehicleJourneySearchResult journey = journeyOn(LocalDate.of(2026, 12, 8));

        assertEquals(600, journey.getDeparture(0).getDelay());
        assertEquals("4", journey.getDeparture(0).getPlatform().getDesignation());
        assertTrue(journey.getDeparture(0).getPlatform().hasChanged());
        assertEquals(0, journey.getArrival(1).getDelay());
        assertEquals("1", journey.getArrival(1).getPlatform().getDesignation());
        assertFalse(journey.getArrival(1).getPlatform().hasChanged());
    }

    @Test
    void cancelsAStopSkippedOnAnotherPlatformOfTheStation() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), ORIGIN_OTHER_PLATFORM, 0, true)));

        VehicleJourneySearchResult journey = journeyOn(LocalDate.of(2026, 12, 8));

        assertTrue(journey.getDeparture(0).isCancelled());
        assertFalse(journey.getArrival(1).isCancelled());
    }

    @Test
    void keepsTheScheduledPlatformWhenTheUpdateNamesNone() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), ORIGIN_WITHOUT_PLATFORM, 600, false)));

        VehicleJourneySearchResult journey = journeyOn(LocalDate.of(2026, 12, 8));

        assertEquals(600, journey.getDeparture(0).getDelay());
        assertEquals("3", journey.getDeparture(0).getPlatform().getDesignation());
        assertFalse(journey.getDeparture(0).getPlatform().hasChanged());
    }

    @Test
    void prefersTheUpdateForTheScheduledPlatform() {
        GtfsRtInMemoryDao.getInstance().updateStopTimeUpdates(List.of(
                update(LocalDate.of(2026, 12, 8), ORIGIN_OTHER_PLATFORM, 600, false),
                update(LocalDate.of(2026, 12, 8), 60)));

        VehicleJourneySearchResult journey = journeyOn(LocalDate.of(2026, 12, 8));

        assertEquals(60, journey.getDeparture(0).getDelay());
        assertFalse(journey.getDeparture(0).getPlatform().hasChanged());
    }

    private VehicleJourneySearchResult journeyOn(LocalDate date) {
        return client.getDatedVehicleJourney(new VehicleJourneyRequest("IC1234", date.atTime(12, 0), null));
    }

    private GtfsRtUpdate update(LocalDate startDate, int delay) {
        return update(startDate, ORIGIN_PLATFORM, delay, false);
    }

    private GtfsRtUpdate update(LocalDate startDate, String stopId, int delay, boolean cancelled) {
        return new GtfsRtUpdate(startDate, TRIP_ID, stopId, ORIGIN_PARENT,
                delay, delay, cancelled, false, null);
    }
}
