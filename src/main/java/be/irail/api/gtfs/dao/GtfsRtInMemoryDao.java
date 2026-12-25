package be.irail.api.gtfs.dao;

import be.irail.api.gtfs.reader.DatedTripId;
import be.irail.api.gtfs.reader.models.GtfsRtUpdate;
import be.irail.api.gtfs.reader.models.Stop;

import java.time.LocalDate;
import java.util.*;

/**
 * In-memory DAO for GTFS-Realtime delay data.
 */
public class GtfsRtInMemoryDao {
    private static final GtfsRtInMemoryDao INSTANCE = new GtfsRtInMemoryDao();

    // Include the service day because one trip id runs on many days.
    private Map<DatedTripId, Map<String, GtfsRtUpdate>> updatesByTripIdAndStop = new HashMap<>();
    private Map<String, Map<DatedTripId, GtfsRtUpdate>> updatesByStopIdAndTrip = new HashMap<>();
    private Set<DatedTripId> canceledTrips = new HashSet<>();

    private GtfsRtInMemoryDao() {
    }

    public static GtfsRtInMemoryDao getInstance() {
        return INSTANCE;
    }

    /**
     * Updates the in-memory store with new GTFS-RT delay data.
     *
     * @param delays the list of new delays
     */
    public void updateStopTimeUpdates(List<GtfsRtUpdate> delays) {
        Map<DatedTripId, Map<String, GtfsRtUpdate>> tripMap = new HashMap<>();
        Map<String, Map<DatedTripId, GtfsRtUpdate>> stopMap = new HashMap<>();

        for (GtfsRtUpdate update : delays) {
            DatedTripId datedTripId = new DatedTripId(update.tripId(), update.startDate());
            tripMap.putIfAbsent(datedTripId, new HashMap<>());
            tripMap.get(datedTripId).put(update.stopId(), update);
            String stopId = Stop.getHafasId(update.parentStopId());
            if (stopId == null) {
                // International parent stops can be name-based; their platform
                // stop often still carries the numeric station identifier.
                stopId = Stop.getHafasId(update.stopId());
            }
            if (stopId != null) {
                stopMap.putIfAbsent(stopId, new HashMap<>());
                stopMap.get(stopId).put(datedTripId, update);
            }
        }
        // Atomic update of the maps (replace content)
        updatesByTripIdAndStop = tripMap;
        updatesByStopIdAndTrip = stopMap;
    }

    public void updateCanceledTrips(Set<DatedTripId> canceledTrips) {
        this.canceledTrips = canceledTrips;
    }

    public Map<String, GtfsRtUpdate> getUpdatesByTripId(String tripId, LocalDate startDate) {
        return updatesByTripIdAndStop.getOrDefault(new DatedTripId(tripId, startDate), new HashMap<>());
    }

    public Map<DatedTripId, GtfsRtUpdate> getUpdatesByHafasStopId(String stopId) {
        return updatesByStopIdAndTrip.get(stopId);
    }

    public boolean isCanceled(String tripId, LocalDate startDate) {
        return canceledTrips.contains(new DatedTripId(tripId, startDate));
    }
}
