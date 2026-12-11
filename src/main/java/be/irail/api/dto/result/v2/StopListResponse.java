package be.irail.api.dto.result.v2;

import java.util.List;

/**
 * The passenger stops in the network that match the requested filter.
 *
 * @param stops the stops matching the request, or all stops when no name filter is applied
 */
public record StopListResponse(List<Stop> stops) {
}
