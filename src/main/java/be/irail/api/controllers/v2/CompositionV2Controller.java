package be.irail.api.controllers.v2;

import be.irail.api.dto.Vehicle;
import be.irail.api.dto.result.v2.Composition;
import be.irail.api.dto.result.v2.CompositionResponse;
import be.irail.api.dto.result.v2.DatedVehicleJourneySummary;
import be.irail.api.exception.notfound.CompositionNotFoundException;
import be.irail.api.riv.JourneyWithOriginAndDestination;
import be.irail.api.service.V2Composition;
import be.irail.api.service.VehicleJourneyCalls;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.springframework.stereotype.Component;

import java.time.ZonedDateTime;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;

@Component
@Path("/v2")
@Produces(MediaType.APPLICATION_JSON)
public class CompositionV2Controller extends V2Controller {
    private final V2Composition composition;

    public CompositionV2Controller(V2Composition composition) {
        this.composition = composition;
    }

    @GET
    @Path("/datedvehiclejourneys/{id}/{date}/composition")
    public CompositionResponse getComposition(@PathParam("id") String id, @PathParam("date") String date) {
        var serviceDate = parseDate(date);
        var reference = VehicleReference.canonical(id);
        if ("BUS".equals(reference.type())) {
            throw new CompositionNotFoundException(id, serviceDate);
        }

        var now = ZonedDateTime.now(BRUSSELS);
        var train = reference.on(serviceDate).map(JourneyWithOriginAndDestination::getVehicle)
                .orElseGet(() -> Vehicle.fromTypeAndNumber(reference.type(), reference.number(), serviceDate));
        var data = composition.getComposition(train, now.toLocalDate());
        var segments = V2Composition.segments(data, VehicleJourneyCalls.find(train), null, true);
        if (segments.isEmpty()) {
            throw new CompositionNotFoundException(id, train.getJourneyStartDate());
        }
        return new CompositionResponse(DatedVehicleJourneySummary.from(train), new Composition(segments));
    }
}
