package be.irail.api.gtfs.dao;

import be.irail.api.gtfs.reader.GtfsReader;
import be.irail.api.gtfs.reader.models.CalendarDate;
import be.irail.api.gtfs.reader.models.PickupDropoffType;
import be.irail.api.gtfs.reader.models.Route;
import be.irail.api.gtfs.reader.models.Stop;
import be.irail.api.gtfs.reader.models.StopTime;
import be.irail.api.gtfs.reader.models.Trip;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Train 538 leaves at 23:50 and arrives at 00:40, yesterday and today. Only its destination differs per day.
 */
public final class MidnightTrainFixture {
    public static final String DESTINATION_YESTERDAY = "8892007";
    public static final String DESTINATION_TODAY = "8891009";
    private static final String ORIGIN = "8814001";

    private MidnightTrainFixture() {
    }

    public static GtfsInMemoryDao daoWithTrain538(LocalDate today) {
        return new GtfsInMemoryDao(new GtfsReader.GtfsData(
                null,
                List.of(),
                List.of(new CalendarDate("yesterday", today.minusDays(1)), new CalendarDate("today", today)),
                List.of(new Route("route", "agency", "IC", "", "", 2)),
                List.of(stop(ORIGIN), stop(DESTINATION_YESTERDAY), stop(DESTINATION_TODAY)),
                List.of(stopTime("trip-yesterday", 85800, ORIGIN, 1),
                        stopTime("trip-yesterday", 88800, DESTINATION_YESTERDAY, 2),
                        stopTime("trip-today", 85800, ORIGIN, 1),
                        stopTime("trip-today", 88800, DESTINATION_TODAY, 2)),
                List.of(new Trip("trip-yesterday", "route", "yesterday", "", 538, 0, null),
                        new Trip("trip-today", "route", "today", "", 538, 0, null))
        ));
    }

    private static StopTime stopTime(String tripId, int offsetSeconds, String hafasId, int sequence) {
        return new StopTime(tripId, offsetSeconds, offsetSeconds, stopId(hafasId), sequence, null,
                PickupDropoffType.SCHEDULED, PickupDropoffType.SCHEDULED);
    }

    private static Stop stop(String hafasId) {
        String id = stopId(hafasId);
        return new Stop(id, null, id, null, 50, 4, null, null, 0, null, null, 0, null, null, Map.of());
    }

    private static String stopId(String hafasId) {
        return "gs:nmbssncb:" + hafasId;
    }
}
