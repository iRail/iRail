package be.irail.api.dto.result.v2;

import java.util.List;

/**
 * The departures from or arrivals at a single station around the requested time.
 *
 * @param station the station whose departures or arrivals are shown
 * @param calls   the services listed for the requested board direction and time
 */
public record StationBoard(Stop station, List<StationBoardCall> calls) {
}
