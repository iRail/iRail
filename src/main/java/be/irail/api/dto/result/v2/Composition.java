package be.irail.api.dto.result.v2;

import java.util.List;

/**
 * The formation of a train over all or part of its journey.
 *
 * @param segments the portions of the journey with formation data or historical statistics, in journey order
 */
public record Composition(List<CompositionSegment> segments) {
}
