package be.irail.api.riv;

import be.irail.api.db.OccupancyDao;
import be.irail.api.db.OccupancyReport;
import be.irail.api.db.Station;
import be.irail.api.db.StationsDao;
import be.irail.api.dto.*;
import be.irail.api.dto.result.LiveboardSearchResult;
import be.irail.api.exception.IrailHttpException;
import be.irail.api.exception.notfound.JourneyNotFoundException;
import be.irail.api.exception.upstream.UpstreamServerException;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.reader.models.Stop;
import be.irail.api.riv.requests.LiveboardRequest;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Client for fetching and parsing NMBS Liveboard data.
 */
@Service
public class NmbsRivLiveboardClient {
    private static final Logger log = LogManager.getLogger(NmbsRivLiveboardClient.class);

    private final NmbsRivRawDataRepository rivDataRepository;
    private final StationsDao stationsDao;
    private final OccupancyDao occupancyDao;

    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public NmbsRivLiveboardClient(
            NmbsRivRawDataRepository rivDataRepository,
            StationsDao stationsDao,
            OccupancyDao occupancyDao
    ) {
        this.rivDataRepository = rivDataRepository;
        this.stationsDao = stationsDao;
        this.occupancyDao = occupancyDao;
    }

    public LiveboardSearchResult getLiveboard(LiveboardRequest request) {
        CachedData<JsonNode> cachedRawData = rivDataRepository.getLiveboardData(request);
        return parseNmbsRawData(request, cachedRawData);
    }

    private LiveboardSearchResult parseNmbsRawData(LiveboardRequest request, CachedData<JsonNode> cachedRawData) {
        JsonNode rawData = cachedRawData.getValue();

        if (rawData == null || rawData.isNull()) {
            throw new UpstreamServerException("The server did not return any data.");
        }

        Station dbStation = request.station();
        StationDto currentStation = convertToModelStation(dbStation, request.language());

        List<DepartureOrArrival> departuresOrArrivals = new ArrayList<>();
        int failedEntries = 0;
        JsonNode entries = rawData.get("entries");
        if (entries != null && entries.isArray()) {
            for (JsonNode entry : entries) {
                if (isServiceTrain(entry)) {
                    continue;
                }
                try {
                    DepartureOrArrival parsedStop = parseStopAtStation(request, currentStation, entry);
                    if (parsedStop != null) {
                        departuresOrArrivals.add(parsedStop);
                    }
                } catch (IrailHttpException e) {
                    // A deliberate HTTP failure carries its own status code and message,
                    // so it must not be downgraded into a skipped entry.
                    throw e;
                } catch (RuntimeException e) {
                    // One unparseable entry should cost one departure, not the whole liveboard.
                    failedEntries++;
                    log.error("Failed to parse liveboard entry for station {}, skipping it: {}",
                            request.station().getIrailId(), entry, e);
                }
            }
        }

        // Losing every single entry is not a liveboard with no departures, it is a failure.
        // Reporting it as such keeps a systemic problem visible instead of serving an empty board.
        if (failedEntries > 0 && departuresOrArrivals.isEmpty()) {
            throw new UpstreamServerException(
                    "Failed to parse all " + failedEntries + " entries returned by the server.");
        }

        return new LiveboardSearchResult(currentStation, departuresOrArrivals);
    }

    private DepartureOrArrival parseStopAtStation(LiveboardRequest request, StationDto currentStation, JsonNode entry) {
        boolean isArrivalBoard = request.timeSelection() == TimeSelection.ARRIVAL;

        String plannedTimeKey = isArrivalBoard ? "PlannedArrival" : "PlannedDeparture";
        if (!entry.hasNonNull(plannedTimeKey)) {
            log.error("Liveboard entry without {}, skipping entry: {}", plannedTimeKey, entry);
            return null;
        }
        LocalDateTime plannedDateTime = LocalDateTime.parse(entry.get(plannedTimeKey).asText(), DATE_TIME_FORMATTER);
        int delay = parseDelayInSeconds(entry, isArrivalBoard ? "ArrivalDelay" : "DepartureDelay");

        String platform = entry.has("Platform") ? entry.get("Platform").asText() : "?";
        boolean hasPlatformChanged = entry.has("PlatformChanged") && entry.get("PlatformChanged").asInt() == 1;

        boolean stopCanceled = entry.has("Status") && "Canceled".equals(entry.get("Status").asText());

        DepartureArrivalState status = null;
        if (entry.has("DepartureStatusNl")) {
            String statusNl = entry.get("DepartureStatusNl").asText();
            if ("aan perron".equals(statusNl)) {
                status = DepartureArrivalState.HALTING;
            }
        }

        if (!entry.hasNonNull("TrainNumber") || !entry.hasNonNull("CommercialType")) {
            log.error("Liveboard entry without TrainNumber or CommercialType, skipping entry: {}", entry);
            return null;
        }
        int journeyNumber = entry.get("TrainNumber").asInt();
        String commercialType = entry.get("CommercialType").asText();

        // Use GTFS for journey start date if possible
        LocalDate journeyStartDate;
        try {
            if (!commercialType.equals("EUR") && !commercialType.equals("ICE")) {
                journeyStartDate = GtfsInMemoryDao.getInstance().getStartDate(journeyNumber, plannedDateTime)
                        .orElseThrow(() -> new JourneyNotFoundException(journeyNumber, plannedDateTime, "Failed to get journey start date from GTFS"));
            } else {
                // Don't even try to lookup Eurostar and ICE trains in the GTFS data
                journeyStartDate = plannedDateTime.toLocalDate();
            }
        } catch (JourneyNotFoundException e) {
            // Riv API contains trains which aren't present in the GTFS data
            journeyStartDate = plannedDateTime.toLocalDate();
        }
        Vehicle vehicle = Vehicle.fromTypeAndNumber(commercialType, journeyNumber, journeyStartDate);

        String directionUic = getDirectionUicCode(entry, isArrivalBoard, journeyStartDate);
        Station directionDbStation = directionUic == null ? null : stationsDao.getStationFromId(directionUic);
        if (directionDbStation == null) {
            log.error("Unknown station " + directionUic + " " + entry.get("DestinationNl"));
            return null;
        }

        StationDto directionStation = convertToModelStation(directionDbStation, request.language());
        String headSign;
        if (entry.has(isArrivalBoard ? "OriginNl" : "DestinationNl")) {
            headSign = entry.get(isArrivalBoard ? "OriginNl" : "DestinationNl").asText();
        } else {
            headSign = directionStation.getStationName();
        }
        vehicle.setDirection(new VehicleDirection(headSign, directionStation));

        DepartureOrArrival stopAtStation = new DepartureOrArrival();
        stopAtStation.setStation(currentStation);
        stopAtStation.setVehicle(vehicle);
        stopAtStation.setScheduledDateTime(plannedDateTime);
        stopAtStation.setDelay(delay);
        stopAtStation.setPlatform(new PlatformInfo(currentStation.getId(), platform, hasPlatformChanged));
        stopAtStation.setIsCancelled(stopCanceled);
        stopAtStation.setStatus(status);
        stopAtStation.setIsExtra(entry.has("status") && "A".equals(entry.get("status").asText()));

        // Occupancy
        stopAtStation.setOccupancy(getOccupancy(stopAtStation));

        return stopAtStation;
    }

    private int parseDelayInSeconds(JsonNode entry, String key) {
        if (!entry.has(key)) {
            return 0;
        }
        String delayStr = entry.get(key).asText();
        String[] parts = delayStr.split(":");
        if (parts.length == 3) {
            try {
                int hours = Integer.parseInt(parts[0]);
                int minutes = Integer.parseInt(parts[1]);
                int seconds = Integer.parseInt(parts[2]);
                return hours * 3600 + minutes * 60 + seconds;
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    private boolean isServiceTrain(JsonNode entry) {
        return entry.has("CommercialType") && "SERV".equals(entry.get("CommercialType").asText());
    }

    private String getDirectionUicCode(JsonNode entry, boolean isArrivalBoard, LocalDate journeyStartDate) {
        String key = isArrivalBoard ? "Origin1UicCode" : "Destination1UicCode";
        if (entry.hasNonNull(key)) {
            return entry.get(key).asText();
        }

        // The start date is known: a time at night could match the run of the day before
        Optional<JourneyWithOriginAndDestination> gtfsJourney = GtfsInMemoryDao.getInstance().getVehicleWithOriginAndDestination(
                entry.get("TrainNumber").asInt(),
                journeyStartDate.atTime(LocalTime.NOON)
        );

        if (gtfsJourney.isPresent()) {
            String stopId = isArrivalBoard ? gtfsJourney.get().getOriginStopId() : gtfsJourney.get().getDestinationStopId();
            return Stop.getHafasId(stopId);
        }
        return null;
    }

    private OccupancyInfo getOccupancy(DepartureOrArrival stop) {
        Integer stopId = extractNumericStopId(stop.getStation().getId());

        List<OccupancyReport> reports = occupancyDao.getOccupancy(
                stop.getVehicle().getId(),
                stop.getScheduledDateTime().toLocalDate()
        ).get(stopId);

        OccupancyReport.OccupancyLevel official = null;
        OccupancyReport.OccupancyLevel spitsgids = null;

        for (OccupancyReport report : reports) {
            if (report.getStopId().equals(stopId)) {
                if (report.getSource() == OccupancyReport.OccupancyReportSource.NMBS) {
                    official = report.getOccupancy();
                } else if (report.getSource() == OccupancyReport.OccupancyReportSource.SPITSGIDS) {
                    spitsgids = report.getOccupancy();
                }
            }
        }
        return new OccupancyInfo(official, spitsgids);
    }

    private Integer extractNumericStopId(String stationId) {
        if (stationId == null) {
            return null;
        }
        try {
            return Integer.parseInt(stationId.replaceAll("\\D+", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private StationDto convertToModelStation(Station dbStation, Language language) {
        if (dbStation == null) {
            return null;
        }
        return new StationDto(
                dbStation.getIrailId(),
                dbStation.getUri(),
                dbStation.getName(),
                dbStation.getName(language), // Default localized name to standard name
                dbStation.getLongitude(),
                dbStation.getLatitude()
        );
    }
}
