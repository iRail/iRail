package be.irail.api.controllers.v2;

import be.irail.api.db.StationsDao;
import be.irail.api.dto.JourneyLeg;
import be.irail.api.dto.TimeSelection;
import be.irail.api.dto.result.v2.*;
import be.irail.api.exception.request.BadRequestException;
import be.irail.api.riv.NmbsRivJourneyPlanningClient;
import be.irail.api.riv.requests.JourneyPlanningRequest;
import be.irail.api.service.V2Composition;
import be.irail.api.service.VehicleJourneyCalls;
import be.irail.api.util.RequestParser;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.springframework.stereotype.Component;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;

@Component
@Path("/v2")
@Produces(MediaType.APPLICATION_JSON)
public class JourneyPlanningV2Controller extends V2Controller {
    private final StationsDao stations;
    private final NmbsRivJourneyPlanningClient journeyPlanning;
    private final V2Composition composition;

    public JourneyPlanningV2Controller(StationsDao stations, NmbsRivJourneyPlanningClient journeyPlanning,
                                       V2Composition composition) {
        this.stations = stations;
        this.journeyPlanning = journeyPlanning;
        this.composition = composition;
    }

    @GET
    @Path("/journeys/{from}/{to}")
    public JourneyPlanningResponse getJourneyPlanning(
            @PathParam("from") String from,
            @PathParam("to") String to,
            @QueryParam("departAt") String departAt,
            @QueryParam("arriveBy") String arriveBy,
            @QueryParam("lang") String lang) {
        if (departAt != null && arriveBy != null) {
            throw new BadRequestException("Specify either departAt or arriveBy", "arriveBy", arriveBy);
        }
        var now = ZonedDateTime.now(BRUSSELS);
        var mode = arriveBy == null ? TimeSelection.DEPARTURE : TimeSelection.ARRIVAL;
        var when = arriveBy == null
                ? (departAt == null ? now.toLocalDateTime() : parseDateTime("departAt", departAt))
                : parseDateTime("arriveBy", arriveBy);
        var request = new JourneyPlanningRequest(station(stations, from, "from"), station(stations, to, "to"), when, mode,
                RequestParser.parseLanguage(lang));
        var result = read(() -> journeyPlanning.getJourneyPlanning(request));
        var journeys = result.getJourneys();
        var candidates = journeys.stream().flatMap(journey -> journey.getLegs().stream())
                .map(leg -> new V2Composition.Candidate(leg.getVehicle(), leg.getDeparture().getScheduledDateTime())).toList();
        var data = composition.enrich(candidates, now);
        var callsByJourney = new HashMap<V2Composition.TrainKey, VehicleJourneyCalls>();
        return new JourneyPlanningResponse(journeys.stream().map(journey -> new JourneyPlan(
                journey.getLegs().stream().map(leg -> leg(leg, callsByJourney, data)).toList(),
                journey.getNotes(), Alert.fromAll(journey.getServiceAlerts()))).toList());
    }

    private static JourneyLegResult leg(JourneyLeg leg, Map<V2Composition.TrainKey, VehicleJourneyCalls> callsByJourney,
                                        Map<V2Composition.TrainKey, V2Composition.Data> data) {
        var vehicle = leg.getVehicle();
        return new JourneyLegResult(leg.getLegType(), JourneyLegEndpoint.from(leg.getDeparture()),
                JourneyLegEndpoint.from(leg.getArrival()), VehicleCall.fromCallsWithEvents(leg.getIntermediateStops()),
                leg.isReachable(), DatedVehicleJourneySummary.from(vehicle), Alert.fromAll(leg.getAlerts()),
                vehicle == null ? null : legComposition(leg, VehicleJourneyCalls.find(callsByJourney, vehicle), data));
    }

    private static Composition legComposition(JourneyLeg leg, VehicleJourneyCalls journeyCalls,
                                              Map<V2Composition.TrainKey, V2Composition.Data> data) {
        var departure = leg.getDeparture();
        var arrival = leg.getArrival();
        String from = VehicleJourneyCalls.id(departure.getStation());
        String to = VehicleJourneyCalls.id(arrival.getStation());
        var ride = journeyCalls.ride(from, to, departure.getScheduledDateTime(), arrival.getScheduledDateTime());
        if (ride == null) {
            var calls = new ArrayList<VehicleJourneyCalls.Call>();
            calls.add(new VehicleJourneyCalls.Call(from, null, departure.getScheduledDateTime()));
            leg.getIntermediateStops().stream().filter(stop -> stop.hasDeparture() || stop.hasArrival())
                    .map(VehicleJourneyCalls::from).forEach(calls::add);
            calls.add(new VehicleJourneyCalls.Call(to, arrival.getScheduledDateTime(), null));
            journeyCalls = new VehicleJourneyCalls(calls);
            ride = new VehicleJourneyCalls.Range(0, calls.size() - 1);
        }
        return V2Composition.forJourney(data, leg.getVehicle(), journeyCalls, ride);
    }
}
