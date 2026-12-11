package be.irail.api.controllers.v2;

import be.irail.api.dto.Language;
import be.irail.api.dto.result.VehicleJourneySearchResult;
import be.irail.api.dto.result.v2.*;
import be.irail.api.exception.notfound.JourneyNotFoundException;
import be.irail.api.exception.upstream.UpstreamServerException;
import be.irail.api.exception.upstream.UpstreamServerParameterException;
import be.irail.api.gtfs.GtfsVehicleJourneyClient;
import be.irail.api.riv.JourneyWithOriginAndDestination;
import be.irail.api.riv.NmbsRivVehicleJourneyClient;
import be.irail.api.service.V2Composition;
import be.irail.api.service.VehicleJourneyCalls;
import be.irail.api.util.RequestParser;
import be.irail.api.util.V2Identifiers;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;

@Component
@Path("/v2")
@Produces(MediaType.APPLICATION_JSON)
public class DatedVehicleJourneyV2Controller extends V2Controller {
    private final NmbsRivVehicleJourneyClient rivVehicle;
    private final GtfsVehicleJourneyClient gtfsVehicle;
    private final V2Composition composition;

    public DatedVehicleJourneyV2Controller(NmbsRivVehicleJourneyClient rivVehicle, GtfsVehicleJourneyClient gtfsVehicle,
                                           V2Composition composition) {
        this.rivVehicle = rivVehicle;
        this.gtfsVehicle = gtfsVehicle;
        this.composition = composition;
    }

    @GET
    @Path("/datedvehiclejourneys/lookup")
    public DatedVehicleJourneyReference lookupVehicleJourney(
            @QueryParam("vehicleRef") String vehicleRef,
            @QueryParam("datetime") String datetime,
            @Context UriInfo uriInfo) {
        var reference = VehicleReference.parse("vehicleRef", vehicleRef);
        var when = parseDateTime("datetime", datetime);
        var date = when.toLocalDate();
        var journey = reference.on(date.minusDays(1)).filter(trip -> runsAt(trip, when))
                .or(() -> reference.on(date))
                .orElseThrow(() -> new JourneyNotFoundException(vehicleRef, when, "Vehicle not found in GTFS data"));
        var vehicleId = V2Identifiers.vehicleId(journey.getVehicle());
        var startDate = journey.tripStartDate().toString();
        var url = uriInfo.getBaseUriBuilder().segment("v2", "datedvehiclejourneys", vehicleId, startDate)
                .build().getRawPath();
        return new DatedVehicleJourneyReference(vehicleId, startDate, url);
    }

    @GET
    @Path("/datedvehiclejourneys/{id}/{date}")
    public DatedVehicleJourneyResponse getVehicle(
            @PathParam("id") String id,
            @PathParam("date") String date,
            @QueryParam("lang") String lang) {
        var serviceDate = parseDate(date);
        var trip = VehicleReference.canonical(id).on(serviceDate)
                .orElseThrow(() -> new JourneyNotFoundException(id, serviceDate));
        var now = ZonedDateTime.now(BRUSSELS);
        var result = vehicleJourney(trip, RequestParser.parseLanguage(lang), now.toLocalDateTime());
        var train = result.getVehicle();
        var journeyCalls = new VehicleJourneyCalls(result.getStops().stream().filter(stop -> stop.hasArrival() || stop.hasDeparture())
                .map(VehicleJourneyCalls::from).toList());
        var departure = serviceDate.atStartOfDay().plusSeconds(trip.originDepartureTime());
        var data = composition.enrich(List.of(new V2Composition.Candidate(train, departure)), now);
        return new DatedVehicleJourneyResponse(DatedVehicleJourneySummary.from(train), VehicleCall.fromCallsWithEvents(result.getStops()),
                Alert.fromAll(result.getAlerts()), V2Composition.forJourney(data, train, journeyCalls, null));
    }

    private VehicleJourneySearchResult vehicleJourney(JourneyWithOriginAndDestination trip, Language lang,
                                                      LocalDateTime now) {
        if (!"BUS".equalsIgnoreCase(trip.vehicleType())
                && (trip.tripStartDate().equals(now.toLocalDate()) || runsAt(trip, now))) {
            try {
                var live = read(() -> rivVehicle.getDatedVehicleJourney(trip, lang));
                var vehicle = live.getVehicle();
                if (trip.tripStartDate().equals(vehicle.getJourneyStartDate())
                        && trip.vehicleNumber() == vehicle.getNumber()
                        && trip.vehicleType().equalsIgnoreCase(vehicle.getType())) {
                    return live;
                }
            } catch (JourneyNotFoundException | UpstreamServerException | UpstreamServerParameterException ignored) {
                // Use scheduled data when the live journey is unavailable.
            }
        }
        return gtfsVehicle.getDatedVehicleJourney(trip, lang);
    }

    private static boolean runsAt(JourneyWithOriginAndDestination trip, LocalDateTime when) {
        var start = trip.tripStartDate().atStartOfDay();
        return !when.isBefore(start.plusSeconds(trip.originDepartureTime()))
                && !when.isAfter(start.plusSeconds(trip.destinationArrivalTime()));
    }
}
