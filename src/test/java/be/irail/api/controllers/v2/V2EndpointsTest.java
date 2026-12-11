package be.irail.api.controllers.v2;

import be.irail.api.db.CompositionDao;
import be.irail.api.db.Station;
import be.irail.api.db.StationsDao;
import be.irail.api.dto.*;
import be.irail.api.dto.result.JourneyPlanningSearchResult;
import be.irail.api.dto.result.LiveboardSearchResult;
import be.irail.api.dto.result.VehicleCompositionSearchResult;
import be.irail.api.dto.result.VehicleJourneySearchResult;
import be.irail.api.dto.vehiclecomposition.RollingMaterialOrientation;
import be.irail.api.dto.vehiclecomposition.RollingMaterialType;
import be.irail.api.dto.vehiclecomposition.TrainComposition;
import be.irail.api.dto.vehiclecomposition.TrainCompositionUnitWithId;
import be.irail.api.gtfs.GtfsVehicleJourneyClient;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.reader.GtfsReader;
import be.irail.api.gtfs.reader.GtfsRtUpdater;
import be.irail.api.gtfs.reader.GtfsUpdater;
import be.irail.api.gtfs.reader.models.CalendarDate;
import be.irail.api.gtfs.reader.models.Route;
import be.irail.api.gtfs.reader.models.StopTime;
import be.irail.api.gtfs.reader.models.Trip;
import be.irail.api.riv.*;
import be.irail.api.riv.requests.JourneyPlanningRequest;
import be.irail.api.riv.requests.LiveboardRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static be.irail.api.gtfs.reader.models.PickupDropoffType.SCHEDULED;
import static be.irail.api.util.TimeZoneConfig.BRUSSELS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:v2-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=none"
})
@ActiveProfiles("test")
class V2EndpointsTest {
    private static final String ID = "008821006";
    private static final Station STATION = new Station(
            "http://irail.be/stations/NMBS/" + ID, "Antwerpen-Centraal", 4.42, 51.22);
    private static final String DESTINATION_ID = "008814001";
    private static final Station DESTINATION = new Station(
            "http://irail.be/stations/NMBS/" + DESTINATION_ID, "Brussel-Zuid", 4.34, 50.84);
    private static final String TRANSFER_ID = "008814308";
    private static final Station TRANSFER = new Station(
            "http://irail.be/stations/NMBS/" + TRANSFER_ID, "Gent-Sint-Pieters", 3.71, 51.04);
    private final ObjectMapper json = new ObjectMapper();

    @LocalServerPort
    int port;
    @MockitoBean
    StationsDao stations;
    @MockitoBean
    NmbsRivLiveboardClient liveboard;
    @MockitoBean
    NmbsRivJourneyPlanningClient planning;
    @MockitoBean
    NmbsRivCompositionClient composition;
    @MockitoBean
    GtfsVehicleJourneyClient vehicle;
    @MockitoBean
    NmbsRivVehicleJourneyClient liveVehicle;
    @MockitoBean
    GtfsUpdater gtfsUpdater;
    @MockitoBean
    GtfsRtUpdater gtfsRtUpdater;
    @Autowired
    CompositionDao history;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void setUp() throws Exception {
        when(stations.getStations("Antwerpen")).thenReturn(List.of(STATION));
        when(stations.getStations("Ant")).thenReturn(List.of(STATION, DESTINATION));
        when(stations.getStations(null)).thenReturn(List.of(STATION, DESTINATION));
        when(stations.getStations("")).thenReturn(List.of(STATION, DESTINATION));
        when(stations.getStationFromId(ID)).thenReturn(STATION);
        when(stations.getStationFromId(DESTINATION_ID)).thenReturn(DESTINATION);
        when(liveboard.getLiveboard(any()))
                .thenReturn(new LiveboardSearchResult(STATION.toDto(Language.EN), List.of()));
        var result = new JourneyPlanningSearchResult();
        result.setJourneys(List.of());
        when(planning.getJourneyPlanning(any())).thenReturn(result);
    }

    @Test
    void stopUsesCanonicalIdsAndNativeNumbers() throws Exception {
        var response = get("/v2/stops?name=Antwerpen");
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        var station = json.readTree(response.body()).path("stops").get(0);
        assertEquals(ID, station.path("id").asText());
        assertTrue(station.path("latitude").isNumber());
        assertFalse(station.has("uri"));
        assertEquals(406, get("/v2/stops", "application/xml").statusCode());
        assertEquals(2, json.readTree(get("/v2/stops").body()).path("stops").size());
        assertEquals(2, json.readTree(get("/v2/stops?name=%20").body()).path("stops").size());
        var ranked = json.readTree(get("/v2/stops?name=%20Ant%20").body()).path("stops");
        assertEquals(ID, ranked.get(0).path("id").asText());
        assertEquals(DESTINATION_ID, ranked.get(1).path("id").asText());
        var empty = get("/v2/stops?name=Unknown");
        assertEquals(200, empty.statusCode());
        assertEquals(0, json.readTree(empty.body()).path("stops").size());
        assertEquals(station, json.readTree(get("/v2/stops/" + station.path("id").asText()).body()));
        assertEquals(404, get("/v2/stops/840000401").statusCode());
    }

    @Test
    void stationBoardsUseTheRequestedStopAndDirection() throws Exception {
        var when = LocalDateTime.of(2026, 11, 21, 12, 30);
        var bus = Vehicle.fromTypeAndNumber("BUS", 537, when.toLocalDate());
        when(liveboard.getLiveboard(any())).thenReturn(
                new LiveboardSearchResult(STATION.toDto(Language.EN), List.of(event(STATION, bus, when))));
        for (String direction : List.of("arrivals", "departures")) {
            var response = get("/v2/stops/" + ID + "/" + direction + "?datetime=2026-11-21T12:30");
            assertEquals(200, response.statusCode());
            var board = json.readTree(response.body());
            assertEquals(ID, board.at("/station/id").asText());
            var call = board.at("/calls/0");
            assertEquals("BUS537", call.at("/datedVehicleJourney/id").asText());
            assertFalse(call.has("composition"));
        }
        verify(liveboard).getLiveboard(new LiveboardRequest(STATION, when, TimeSelection.ARRIVAL, Language.EN));
        verify(liveboard).getLiveboard(new LiveboardRequest(STATION, when, TimeSelection.DEPARTURE, Language.EN));
        assertEquals(400, get("/v2/stops/BE.NMBS." + ID + "/arrivals").statusCode());
        assertEquals(404, get("/v2/stops/840000401/departures").statusCode());
        assertEquals(404, get("/v2/liveboard/" + ID + "/departures").statusCode());
        assertEquals(404, get("/v2/liveboard/departure/" + ID).statusCode());
    }

    @Test
    void journeyPlanningAcceptsDepartureOrArrivalTime() throws Exception {
        var path = "/v2/journeys/" + ID + "/" + DESTINATION_ID;
        var response = get(path + "?arriveBy=2026-11-21T11:30Z");
        assertEquals(200, response.statusCode());
        assertTrue(json.readTree(response.body()).path("journeys").isArray());
        verify(planning).getJourneyPlanning(new JourneyPlanningRequest(
                STATION, DESTINATION, LocalDateTime.of(2026, 11, 21, 12, 30), TimeSelection.ARRIVAL, Language.EN));
        assertEquals(200, get(path + "?departAt=2026-11-21T12:30").statusCode());
        verify(planning).getJourneyPlanning(new JourneyPlanningRequest(
                STATION, DESTINATION, LocalDateTime.of(2026, 11, 21, 12, 30), TimeSelection.DEPARTURE, Language.EN));
        var before = ZonedDateTime.now(BRUSSELS).toLocalDateTime();
        assertEquals(200, get(path).statusCode());
        var after = ZonedDateTime.now(BRUSSELS).toLocalDateTime();
        verify(planning).getJourneyPlanning(argThat(request -> request.timeSelection() == TimeSelection.DEPARTURE
                && !request.dateTime().isBefore(before) && !request.dateTime().isAfter(after)));
        assertEquals(400, get(path + "?departAt=2026-11-21T12:30&arriveBy=2026-11-21T14:30").statusCode());
        assertEquals(400, get(path + "?departAt=2026-02-30T12:30").statusCode());
    }

    @Test
    void vehicleAndCompositionValidateTrainIdAtTheBoundary() throws Exception {
        assertEquals(400, get("/v2/datedvehiclejourneys/BE.NMBS.IC538/2026-11-21").statusCode());
        assertEquals(400, get("/v2/datedvehiclejourneys/IC538/2026-11-21T12:30").statusCode());
        assertEquals(400, get("/v2/datedvehiclejourneys/BE.NMBS.IC538/2026-11-21/composition").statusCode());
        assertEquals(400, get("/v2/datedvehiclejourneys/IC538/2026-02-30/composition").statusCode());
        assertEquals(404, get("/v2/datedvehiclejourneys/BUS538/2026-11-21/composition").statusCode());
    }

    @Test
    void lookupNormalizesReferencesAndResolvesTheExactServiceDate() throws Exception {
        var date = LocalDate.of(2020, 5, 18);
        var next = date.plusDays(1);
        var timetable = new GtfsReader.GtfsData(null, List.of(),
                List.of(new CalendarDate("first", date), new CalendarDate("second", next)),
                List.of(new Route("ic", null, "IC", "", null, 2),
                        new Route("bus", null, "BUS", "", null, 3),
                        new Route("s10", null, "S10", "", null, 2)),
                List.of(), List.of(
                stopTime("overnight", ID, 84600, 0), stopTime("overnight", DESTINATION_ID, 88200, 1),
                stopTime("daytime", ID, 43200, 0), stopTime("daytime", DESTINATION_ID, 45000, 1),
                stopTime("replacement", ID, 43200, 0), stopTime("replacement", DESTINATION_ID, 45200, 1),
                stopTime("local", ID, 43200, 0), stopTime("local", DESTINATION_ID, 45000, 1)),
                List.of(new Trip("overnight", "ic", "first", "", 537, 0, null),
                        new Trip("daytime", "ic", "second", "", 537, 0, null),
                        new Trip("replacement", "bus", "second", "", 537, 0, null),
                        new Trip("local", "s10", "second", "", 4522, 0, null)));
        when(vehicle.getDatedVehicleJourney(any(JourneyWithOriginAndDestination.class), any(Language.class)))
                .thenAnswer(invocation -> {
                    var trip = invocation.getArgument(0, JourneyWithOriginAndDestination.class);
                    return new VehicleJourneySearchResult(trip.getVehicle(), List.of(), List.of());
                });
        var originalGtfs = GtfsInMemoryDao.getInstance();
        GtfsInMemoryDao.setInstance(new GtfsInMemoryDao(timetable));
        try {
            var lookup = "/v2/datedvehiclejourneys/lookup?";
            var overnightTime = "&datetime=2020-05-19T00:15";
            var overnightUrl = "/v2/datedvehiclejourneys/IC537/" + date;
            for (var reference : List.of("IC537", "537", "ic%20537")) {
                var match = get(lookup + "vehicleRef=" + reference + overnightTime);
                assertEquals(200, match.statusCode());
                var identity = json.readTree(match.body());
                assertEquals("IC537", identity.path("vehicleId").asText());
                assertEquals(date.toString(), identity.path("journeyStartDate").asText());
                assertEquals(overnightUrl, identity.path("url").asText());
            }
            var daytimeUrl = "/v2/datedvehiclejourneys/IC537/" + next;
            var daytime = get(lookup + "vehicleRef=537&datetime=2020-05-19T00:45");
            assertEquals(daytimeUrl, json.readTree(daytime.body()).path("url").asText());

            var busUrl = "/v2/datedvehiclejourneys/BUS537/" + next;
            var bus = get(lookup + "vehicleRef=BUS%20537" + overnightTime);
            assertEquals(200, bus.statusCode());
            assertEquals(busUrl, json.readTree(bus.body()).path("url").asText());
            assertEquals("BUS537", json.readTree(get(busUrl).body()).at("/summary/id").asText());
            assertEquals(404, get("/v2/datedvehiclejourneys/BUS537/" + date).statusCode());
            var local = get(lookup + "vehicleRef=S10%204522" + overnightTime);
            assertEquals("S104522", json.readTree(local.body()).path("vehicleId").asText());
            assertEquals(date.toString(), json.readTree(get(overnightUrl).body()).at("/summary/journeyStartDate").asText());
            assertEquals(next.toString(), json.readTree(get(daytimeUrl).body()).at("/summary/journeyStartDate").asText());
            assertEquals(400, get(lookup + "vehicleRef=IC537").statusCode());
            assertEquals(400, get(lookup + "vehicleRef=IC537%2042" + overnightTime).statusCode());
            assertEquals(400, get(lookup + "datetime=2020-05-19T00:15").statusCode());
            assertEquals(404, get(lookup + "vehicleRef=RE537" + overnightTime).statusCode());
            assertEquals(404, get(lookup + "vehicleRef=99999" + overnightTime).statusCode());
        } finally {
            GtfsInMemoryDao.setInstance(originalGtfs);
        }
    }

    @Test
    void vehicleSerializesCompositionOnceWithTypedCarriageData() throws Exception {
        var train = Vehicle.fromTypeAndNumber("IC", 95849, LocalDate.of(2020, 5, 18));
        var departure = new DepartureOrArrival().setStation(STATION.toDto(Language.EN))
                .setScheduledDateTime(train.getJourneyStartDate().atTime(12, 30)).setVehicle(train).setDelay(90);
        var arrival = new DepartureOrArrival().setStation(DESTINATION.toDto(Language.EN))
                .setScheduledDateTime(train.getJourneyStartDate().atTime(13, 5)).setVehicle(train);
        var trip = new JourneyWithOriginAndDestination(train.getJourneyStartDate(), "vehicle-fixture", "IC",
                train.getNumber(), ID, 45000, DESTINATION_ID, 47100, 2, List.of());
        when(vehicle.getDatedVehicleJourney(trip, Language.EN)).thenReturn(new VehicleJourneySearchResult(train,
                List.of(new DepartureAndArrival().setDeparture(departure),
                        new DepartureAndArrival().setArrival(event(TRANSFER, train, train.getJourneyStartDate().atTime(12, 45)))
                                .setDeparture(event(TRANSFER, train, train.getJourneyStartDate().atTime(12, 47))),
                        new DepartureAndArrival().setArrival(arrival)),
                List.of()));
        when(composition.getCachedComposition(any())).thenReturn(formation(train, 9584901));

        var gtfs = mock(GtfsInMemoryDao.class);
        when(gtfs.getVehicleOnServiceDate(95849, train.getJourneyStartDate(), "IC")).thenReturn(Optional.of(trip));
        var originalGtfs = GtfsInMemoryDao.getInstance();
        GtfsInMemoryDao.setInstance(gtfs);
        HttpResponse<String> response;
        try {
            response = get("/v2/datedvehiclejourneys/IC95849/2020-05-18");
            assertEquals(404, get("/v2/datedvehiclejourneys/IC95849/2020-05-19").statusCode());
        } finally {
            GtfsInMemoryDao.setInstance(originalGtfs);
        }
        assertEquals(200, response.statusCode());
        var result = json.readTree(response.body());
        assertEquals("IC95849", result.path("summary").path("id").asText());
        var call = result.path("stops").get(0);
        assertEquals(ID, call.path("station").path("id").asText());
        assertFalse(call.has("arrival"));
        assertEquals("2020-05-18T12:45+02:00", result.at("/stops/1/arrival/scheduledDateTime").asText());
        assertEquals("2020-05-18T12:47+02:00", result.at("/stops/1/departure/scheduledDateTime").asText());
        assertEquals("2020-05-18T13:05+02:00", result.at("/stops/2/arrival/scheduledDateTime").asText());
        assertFalse(result.at("/stops/2").has("departure"));
        var event = call.path("departure");
        assertEquals("2020-05-18T12:30+02:00", event.path("scheduledDateTime").asText());
        assertEquals(90, event.path("delay").intValue());
        assertTrue(event.path("canceled").isBoolean());
        assertFalse(event.has("datedVehicleJourney"));
        assertFalse(event.has("train"));
        var unit = result.at("/composition/segments/0").path("units").get(0);
        assertEquals(64, unit.path("seatsSecondClass").intValue());
        assertFalse(unit.has("materialNumber"));
    }

    @Test
    void datedVehicleJourneyUsesLiveDataOnlyWhenTheRunMatches() throws Exception {
        var date = ZonedDateTime.now(BRUSSELS).toLocalDate();
        var trip = new JourneyWithOriginAndDestination(date, "live-fixture", "IC", 95845,
                ID, 43200, DESTINATION_ID, 45000, 2, List.of());
        var mismatched = new VehicleJourneySearchResult(Vehicle.fromTypeAndNumber("IC", 95845, date.minusDays(1)),
                List.of(), List.of());
        var live = trip.getVehicle();
        live.setDirection(new VehicleDirection("Live destination", DESTINATION.toDto(Language.EN)));
        when(liveVehicle.getDatedVehicleJourney(trip, Language.EN))
                .thenReturn(mismatched, new VehicleJourneySearchResult(live, List.of(), List.of()));
        when(vehicle.getDatedVehicleJourney(trip, Language.EN))
                .thenReturn(new VehicleJourneySearchResult(trip.getVehicle(), List.of(), List.of()));

        var gtfs = mock(GtfsInMemoryDao.class);
        when(gtfs.getVehicleOnServiceDate(95845, date, "IC")).thenReturn(Optional.of(trip));
        var originalGtfs = GtfsInMemoryDao.getInstance();
        GtfsInMemoryDao.setInstance(gtfs);
        try {
            var path = "/v2/datedvehiclejourneys/IC95845/" + date;
            var fallback = get(path);
            assertEquals(200, fallback.statusCode());
            assertEquals(date.toString(), json.readTree(fallback.body()).at("/summary/journeyStartDate").asText());
            verify(vehicle).getDatedVehicleJourney(trip, Language.EN);
            var resolved = get(path);
            assertEquals(200, resolved.statusCode());
            assertEquals("Live destination", json.readTree(resolved.body()).at("/summary/direction").asText());
        } finally {
            GtfsInMemoryDao.setInstance(originalGtfs);
        }
    }

    @Test
    void boardAndJourneyUseSegmentsThatTouchThePassengerRide() throws Exception {
        var date = LocalDate.of(2020, 5, 18);
        var train = Vehicle.fromTypeAndNumber("IC", 95847, date);
        var gtfs = mock(GtfsInMemoryDao.class);
        when(gtfs.getVehicleOnServiceDate(train.getNumber(), date, "IC"))
                .thenReturn(Optional.of(new JourneyWithOriginAndDestination(date, "fixture", "IC", train.getNumber(),
                        "8821006", 43200, "8814001", 45000, 3, List.of(TRANSFER_ID))));
        when(gtfs.getStopTimesForTrip("fixture")).thenReturn(List.of(
                stopTime(ID, 43200, 43200, 0), stopTime(TRANSFER_ID, 43800, 43920, 1),
                stopTime(DESTINATION_ID, 45000, 45000, 2)));
        var incoming = new TrainComposition(train, STATION, TRANSFER, "Planning", formation(train, 9584701).getSegments().getFirst().getUnits());
        var outgoing = new TrainComposition(train, TRANSFER, DESTINATION, "Planning", formation(train, 9584702).getSegments().getFirst().getUnits());
        when(composition.getCachedComposition(any()))
                .thenReturn(new VehicleCompositionSearchResult(train, List.of(outgoing, incoming)));
        when(stations.getStationFromId(TRANSFER_ID)).thenReturn(TRANSFER);
        when(liveboard.getLiveboard(any())).thenAnswer(invocation -> {
            var request = invocation.getArgument(0, be.irail.api.riv.requests.LiveboardRequest.class);
            var time = request.timeSelection() == TimeSelection.ARRIVAL ? date.atTime(12, 10) : date.atTime(12, 12);
            return new LiveboardSearchResult(TRANSFER.toDto(Language.EN), List.of(event(TRANSFER, train, time)));
        });
        var leg = new JourneyLeg(event(STATION, train, date.atTime(12, 0)), event(DESTINATION, train, date.atTime(12, 30)));
        leg.setVehicle(train);
        leg.setLegType(JourneyLegType.JOURNEY);
        var journey = new Journey();
        journey.setLegs(List.of(leg));
        var routes = new JourneyPlanningSearchResult();
        routes.setJourneys(List.of(journey));
        when(planning.getJourneyPlanning(any())).thenReturn(routes);

        var originalGtfs = GtfsInMemoryDao.getInstance();
        GtfsInMemoryDao.setInstance(gtfs);
        try {
            var departure = get("/v2/stops/" + TRANSFER_ID + "/departures?datetime=2020-05-18T12:00:00");
            var arrival = get("/v2/stops/" + TRANSFER_ID + "/arrivals?datetime=2020-05-18T12:00:00");
            var plan = get("/v2/journeys/" + ID + "/" + DESTINATION_ID + "?departAt=2020-05-18T12:00");
            assertEquals(200, departure.statusCode());
            assertEquals(200, arrival.statusCode());
            assertEquals(200, plan.statusCode());
            var boardCall = json.readTree(departure.body()).at("/calls/0");
            assertEquals("IC95847", boardCall.at("/datedVehicleJourney/id").asText());
            assertEquals(TRANSFER_ID, boardCall.at("/composition/segments/0/fromStationId").asText());
            assertEquals(ID, json.readTree(arrival.body()).at("/calls/0/composition/segments/0/fromStationId").asText());
            var journeyLeg = json.readTree(plan.body()).at("/journeys/0/legs/0");
            assertEquals("IC95847", journeyLeg.at("/datedVehicleJourney/id").asText());
            var planned = journeyLeg.at("/composition/segments");
            assertEquals(2, planned.size());
            assertEquals(ID, planned.get(0).path("fromStationId").asText());
            assertEquals(TRANSFER_ID, planned.get(1).path("fromStationId").asText());
        } finally {
            GtfsInMemoryDao.setInstance(originalGtfs);
        }
    }

    private static StopTime stopTime(String id, int arrival, int departure, int sequence) {
        return new StopTime("fixture", arrival, departure, id.substring(2), sequence, null, SCHEDULED, SCHEDULED);
    }

    private static StopTime stopTime(String trip, String id, int time, int sequence) {
        return new StopTime(trip, time, time, id.substring(2), sequence, null, SCHEDULED, SCHEDULED);
    }

    private static DepartureOrArrival event(Station station, Vehicle vehicle, LocalDateTime time) {
        return new DepartureOrArrival().setStation(station.toDto(Language.EN))
                .setVehicle(vehicle).setScheduledDateTime(time);
    }

    @Test
    void compositionUsesExactServiceDateAndRefreshesHistoryAfterWrites() throws Exception {
        var date = LocalDate.of(2020, 5, 18);
        var train = Vehicle.fromTypeAndNumber("IC", 95848, date);
        var previous = Vehicle.fromTypeAndNumber("IC", train.getNumber(), date.minusWeeks(1));
        var path = "/v2/datedvehiclejourneys/IC95848/" + date + "/composition";
        when(composition.getComposition(any())).thenReturn(new VehicleCompositionSearchResult(train, List.of()));
        assertEquals(404, get(path).statusCode());

        var previousFormation = formation(previous, 9584801);
        history.storeComposition(previous, previousFormation);
        history.storeComposition(previous, previousFormation);
        jdbc.update("""
                INSERT INTO composition_history
                    (journey_type, journey_number, journey_start_date, from_station_id, to_station_id, passenger_unit_count)
                VALUES (?, ?, ?, ?, ?, ?)
                """, "IC", 95848, previous.getJourneyStartDate(), ID.substring(2), DESTINATION_ID.substring(2), 1);
        var response = get(path);
        assertEquals(200, response.statusCode());
        var baseline = json.readTree(response.body()).at("/composition/segments/0");
        assertFalse(baseline.has("units"));
        assertEquals(ID, baseline.path("fromStationId").asText());
        assertEquals(DESTINATION_ID, baseline.path("toStationId").asText());
        assertEquals(1, baseline.path("statistics").path("sampleCount").asInt());
        assertEquals(1.0, baseline.path("statistics").path("median").asDouble());

        history.storeComposition(train, formation(train, 9584802));
        assertEquals(1, history.getArchivedComposition(train).size());
        response = get(path);
        assertEquals(200, response.statusCode());
        var actual = json.readTree(response.body());
        assertEquals(date.toString(), actual.path("datedVehicleJourney").path("journeyStartDate").asText());
        var section = actual.at("/composition/segments/0");
        assertEquals(1, section.path("statistics").path("sampleCount").asInt());
        assertEquals("9584802", section.path("units").get(0).path("uicCode").asText());
    }

    @Test
    void archiveRestoresCarriagesInOrderWithTheCabFacingOut() {
        var train = Vehicle.fromTypeAndNumber("IC", 95846, LocalDate.of(2020, 5, 18));
        var units = List.of(unit("AM08", "A", 9584601), unit("AM08", "D", 9584602),
                unit("M6", "A", 9584603), unit("M7", "M7BX", 9584604), unit("M7", "M7BX", 9584605));
        history.storeComposition(train, new VehicleCompositionSearchResult(train,
                List.of(new TrainComposition(train, STATION, DESTINATION, "Planning", units))));

        var restored = history.getArchivedComposition(train).getFirst();
        var oriented = restored.getUnits().stream().map(unit -> unit.getMaterialType().getOrientation()).toList();
        assertEquals(List.of(RollingMaterialOrientation.LEFT, RollingMaterialOrientation.RIGHT,
                        RollingMaterialOrientation.LEFT, RollingMaterialOrientation.RIGHT, RollingMaterialOrientation.RIGHT),
                oriented);
    }

    private static VehicleCompositionSearchResult formation(Vehicle train, long uicCode) {
        return new VehicleCompositionSearchResult(train,
                List.of(new TrainComposition(train, STATION, DESTINATION, "Planning", List.of(unit("M7", "M7B", uicCode)))));
    }

    private static TrainCompositionUnitWithId unit(String type, String subtype, long uicCode) {
        var unit = new TrainCompositionUnitWithId(new RollingMaterialType(type, subtype));
        unit.setUicCode(uicCode).setMaterialNumber(100);
        unit.setSeatsSecondClass(64);
        return unit;
    }

    private HttpResponse<String> get(String path) throws Exception {
        return get(path, "application/json");
    }

    private HttpResponse<String> get(String path, String accept) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Accept", accept).build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
