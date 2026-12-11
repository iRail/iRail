package be.irail.api.controllers.v2;

import be.irail.api.db.StationsDao;
import be.irail.api.dto.result.v2.Stop;
import be.irail.api.dto.result.v2.StopListResponse;
import be.irail.api.util.RequestParser;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.springframework.stereotype.Component;

@Component
@Path("/v2")
@Produces(MediaType.APPLICATION_JSON)
public class StopsV2Controller extends V2Controller {
    private final StationsDao stations;

    public StopsV2Controller(StationsDao stations) {
        this.stations = stations;
    }

    @GET
    @Path("/stops")
    public StopListResponse getStops(@QueryParam("name") String name, @QueryParam("lang") String lang) {
        var language = RequestParser.parseLanguage(lang);
        return new StopListResponse(stations.getStations(name == null ? null : name.strip()).stream()
                .map(station -> Stop.from(station.toDto(language)))
                .filter(stop -> stop.id() != null).toList());
    }

    @GET
    @Path("/stops/{id}")
    public Stop getStop(@PathParam("id") String id, @QueryParam("lang") String lang) {
        return Stop.from(stop(stations, id).toDto(RequestParser.parseLanguage(lang)));
    }
}
