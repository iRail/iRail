package be.irail.api.dto.result.v2;

import be.irail.api.db.CompositionStatistics;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The formation of a train over a stretch of its route between two stops.
 *
 * @param fromStationId the identifier of the station where this formation segment begins
 * @param toStationId   the identifier of the station where this formation segment ends
 * @param source        the source system for the formation data, if included
 * @param units         the rolling stock units in formation order, if formation data is available
 * @param statistics    historical passenger carriage counts summarized for this segment, if available
 */
@JsonInclude(NON_NULL)
public record CompositionSegment(String fromStationId, String toStationId, String source,
                                 List<CompositionUnit> units, CompositionStatistics statistics) {
}
