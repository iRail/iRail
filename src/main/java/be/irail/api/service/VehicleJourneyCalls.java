package be.irail.api.service;

import be.irail.api.dto.DepartureAndArrival;
import be.irail.api.dto.DepartureOrArrival;
import be.irail.api.dto.StationDto;
import be.irail.api.dto.Vehicle;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.reader.models.Stop;
import be.irail.api.gtfs.reader.models.StopTime;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

import static be.irail.api.util.V2Identifiers.stationIdOrNull;

public record VehicleJourneyCalls(List<Call> calls) {
    public record Call(String stationId, LocalDateTime arrival, LocalDateTime departure) {
    }

    public record BoardCall(Range range, LocalDateTime departure) {
    }

    public record Range(int from, int to) {
        boolean overlaps(Range other) {
            return other != null && from < other.to && other.from < to;
        }
    }

    public static VehicleJourneyCalls find(Map<V2Composition.TrainKey, VehicleJourneyCalls> cachedCalls, Vehicle vehicle) {
        if (vehicle == null) {
            return new VehicleJourneyCalls(List.of());
        }

        return cachedCalls.computeIfAbsent(V2Composition.TrainKey.from(vehicle), key -> find(vehicle));
    }

    public static VehicleJourneyCalls find(Vehicle vehicle) {
        var gtfs = GtfsInMemoryDao.getInstance();
        if (gtfs == null) {
            return new VehicleJourneyCalls(List.of());
        }

        var date = vehicle.getJourneyStartDate();
        var trip = gtfs.getVehicleOnServiceDate(vehicle.getNumber(), date, vehicle.getType());
        if (trip.isEmpty()) {
            return new VehicleJourneyCalls(List.of());
        }

        var calls = gtfs.getStopTimesForTrip(trip.get().getTripId()).stream()
                .filter(StopTime::hasScheduledPassengerExchange)
                .map(time -> new Call(stationId(gtfs.getStop(time, date), time.stopId()),
                        time.getArrivalTime(date), time.getDepartureTime(date)))
                .toList();
        return new VehicleJourneyCalls(calls);
    }

    public static Call from(DepartureAndArrival call) {
        return new Call(id(call.getStation()), time(call.getArrival()), time(call.getDeparture()));
    }

    private static String stationId(Stop platform, String stopId) {
        String hafas = platform == null ? null : Stop.getHafasId(platform.parentStation());
        if (hafas == null) {
            hafas = Stop.getHafasId(stopId);
        }

        return hafas == null ? null : "00" + hafas;
    }

    public static String id(StationDto station) {
        return station == null ? null : stationIdOrNull(station.getId());
    }

    private static LocalDateTime time(DepartureOrArrival event) {
        return event == null ? null : event.getScheduledDateTime();
    }

    Range segment(String from, String to) {
        return range(index(from, call -> true), index(to, call -> true));
    }

    public Range ride(String from, String to, LocalDateTime departure, LocalDateTime arrival) {
        return range(timedIndex(from, departure, false), timedIndex(to, arrival, true));
    }

    public BoardCall board(String id, LocalDateTime time, boolean arrival) {
        int at = timedIndex(id, time, arrival);
        if (at < 0) {
            return null;
        }

        if (!arrival && at + 1 < calls.size()) {
            return new BoardCall(new Range(at, at + 1), time);
        }

        if (arrival && at > 0) {
            return new BoardCall(new Range(at - 1, at), calls.get(at - 1).departure());
        }

        return null;
    }

    private int timedIndex(String id, LocalDateTime time, boolean arrival) {
        if (time == null) {
            return index(id, call -> true);
        }

        int timed = index(id, call -> time.equals(arrival ? call.arrival() : call.departure()));
        // A uniquely served station remains identifiable when GTFS and RIV schedules disagree.
        return timed >= 0 ? timed : index(id, call -> true);
    }

    private int index(String id, Predicate<Call> matches) {
        if (id == null) {
            return -1;
        }

        int position = -1;
        for (int i = 0; i < calls.size(); i++) {
            Call call = calls.get(i);
            if (Objects.equals(id, call.stationId()) && matches.test(call)) {
                if (position >= 0) {
                    return -1;
                }

                position = i;
            }
        }
        return position;
    }

    private static Range range(int from, int to) {
        return from >= 0 && from < to ? new Range(from, to) : null;
    }
}
