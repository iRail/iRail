package be.irail.api.controllers.v2;

import be.irail.api.db.Station;
import be.irail.api.db.StationsDao;
import be.irail.api.dto.TimeSelection;
import be.irail.api.dto.result.v2.*;
import be.irail.api.riv.NmbsRivLiveboardClient;
import be.irail.api.riv.requests.LiveboardRequest;
import be.irail.api.service.V2Composition;
import be.irail.api.service.VehicleJourneyCalls;
import be.irail.api.util.RequestParser;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;

@Component
@Path("/v2")
@Produces(MediaType.APPLICATION_JSON)
public class StationBoardV2Controller extends V2Controller {
    private final StationsDao stations;
    private final NmbsRivLiveboardClient liveboard;
    private final V2Composition composition;

    public StationBoardV2Controller(StationsDao stations, NmbsRivLiveboardClient liveboard, V2Composition composition) {
        this.stations = stations;
        this.liveboard = liveboard;
        this.composition = composition;
    }

    @GET
    @Path("/stops/{id}/departures")
    public StationBoard getDepartures(
            @PathParam("id") String id,
            @QueryParam("datetime") String datetime,
            @QueryParam("lang") String lang) {
        return board(id, TimeSelection.DEPARTURE, datetime, lang);
    }

    @GET
    @Path("/stops/{id}/arrivals")
    public StationBoard getArrivals(
            @PathParam("id") String id,
            @QueryParam("datetime") String datetime,
            @QueryParam("lang") String lang) {
        return board(id, TimeSelection.ARRIVAL, datetime, lang);
    }

    private StationBoard board(String id, TimeSelection mode, String datetime, String lang) {
        Station station = stop(stations, id);
        var now = ZonedDateTime.now(BRUSSELS);
        boolean arrival = mode == TimeSelection.ARRIVAL;
        var when = datetime == null ? now.toLocalDateTime() : parseDateTime("datetime", datetime);
        var request = new LiveboardRequest(station, when, mode, RequestParser.parseLanguage(lang));
        var result = liveboard.getLiveboard(request);

        var callsByJourney = new HashMap<V2Composition.TrainKey, VehicleJourneyCalls>();
        var calls = result.getStops().stream().map(event -> {
            var journeyCalls = VehicleJourneyCalls.find(callsByJourney, event.getVehicle());
            var call = journeyCalls.board(id, event.getScheduledDateTime(), arrival);
            return new BoardEntry(event, journeyCalls, call);
        }).toList();
        var candidates = calls.stream().map(call -> new V2Composition.Candidate(call.event().getVehicle(),
                arrival ? call.precedingDeparture() : call.event().getScheduledDateTime())).toList();
        var data = composition.enrich(candidates, now);
        return new StationBoard(Stop.from(result.getStation()), calls.stream()
                .map(call -> new StationBoardCall(DatedVehicleJourneySummary.from(call.event().getVehicle()),
                        DepartureOrArrival.from(call.event()), call.composition(data, id, arrival))).toList());
    }

    private record BoardEntry(be.irail.api.dto.DepartureOrArrival event, VehicleJourneyCalls journeyCalls,
                              VehicleJourneyCalls.BoardCall call) {
        LocalDateTime precedingDeparture() {
            return call == null ? null : call.departure();
        }

        Composition composition(Map<V2Composition.TrainKey, V2Composition.Data> data,
                                String stationId, boolean arrival) {
            if (event.getVehicle() == null) {
                return null;
            }

            if (call != null) {
                return V2Composition.forJourney(data, event.getVehicle(), journeyCalls, call.range());
            }
            var train = data.getOrDefault(V2Composition.TrainKey.from(event.getVehicle()), V2Composition.Data.EMPTY);
            return V2Composition.atBoundary(train, stationId, arrival);
        }
    }
}
