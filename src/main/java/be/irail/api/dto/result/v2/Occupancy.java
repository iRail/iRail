package be.irail.api.dto.result.v2;

import be.irail.api.dto.OccupancyInfo;
import be.irail.api.dto.OccupancyLevelDTO;
import com.fasterxml.jackson.annotation.JsonInclude;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The reported level of crowding aboard a service at a particular stop.
 *
 * @param official  the occupancy level reported by the carrier, if available
 * @param spitsgids the occupancy level reported by passengers through Spitsgids, if available
 */
@JsonInclude(NON_NULL)
public record Occupancy(OccupancyLevelDTO official, OccupancyLevelDTO spitsgids) {

    static Occupancy from(OccupancyInfo occupancy) {
        var official = known(occupancy.getOfficialLevel());
        var spitsgids = known(occupancy.getSpitsgidsLevel());
        return official == null && spitsgids == null ? null : new Occupancy(official, spitsgids);
    }

    private static OccupancyLevelDTO known(OccupancyLevelDTO level) {
        return level == OccupancyLevelDTO.UNKNOWN ? null : level;
    }
}
