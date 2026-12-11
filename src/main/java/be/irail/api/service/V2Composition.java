package be.irail.api.service;

import be.irail.api.config.Metrics;
import be.irail.api.db.CompositionDao;
import be.irail.api.db.CompositionDao.SegmentKey;
import be.irail.api.db.CompositionStatistics;
import be.irail.api.dto.Vehicle;
import be.irail.api.dto.result.v2.Composition;
import be.irail.api.dto.result.v2.CompositionSegment;
import be.irail.api.dto.result.v2.CompositionUnit;
import be.irail.api.dto.vehiclecomposition.TrainComposition;
import be.irail.api.exception.InternalProcessingException;
import be.irail.api.exception.IrailHttpException;
import be.irail.api.exception.notfound.CompositionNotFoundException;
import be.irail.api.exception.notfound.IrailNotFoundException;
import be.irail.api.riv.NmbsRivCompositionClient;
import com.codahale.metrics.Meter;
import com.codahale.metrics.Timer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.*;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;
import static be.irail.api.util.V2Identifiers.stationIdOrNull;
import static be.irail.api.util.V2Identifiers.vehicleId;

@Service
public class V2Composition {
    private static final Logger log = LoggerFactory.getLogger(V2Composition.class);
    private static final int ENRICHMENT_WORKERS = 4;
    private static final int ENRICHMENT_WAIT_MILLIS = 1000;

    private final CompositionDao dao;
    private final NmbsRivCompositionClient client;
    private final ExecutorService workers = new ThreadPoolExecutor(ENRICHMENT_WORKERS, ENRICHMENT_WORKERS,
            0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofVirtual().name("composition-enrichment-", 0).factory());
    private final Map<TrainKey, CompletableFuture<List<TrainComposition>>> inFlight = new ConcurrentHashMap<>();
    private final Meter cacheHits = Metrics.getRegistry().meter("V2 composition, cache hit");
    private final Meter cacheMisses = Metrics.getRegistry().meter("V2 composition, cache miss");
    private final Meter fetches = Metrics.getRegistry().meter("V2 composition, enrichment fetch");
    private final Timer waitTime = Metrics.getRegistry().timer("V2 composition, enrichment wait");

    V2Composition(CompositionDao dao, NmbsRivCompositionClient client) {
        this.dao = dao;
        this.client = client;
    }

    public record TrainKey(String id, LocalDate serviceDate) {
        public static TrainKey from(Vehicle vehicle) {
            return new TrainKey(vehicleId(vehicle), vehicle.getJourneyStartDate());
        }
    }

    public record Candidate(Vehicle vehicle, LocalDateTime departure) {
    }

    public record Data(List<TrainComposition> actual, Map<SegmentKey, CompositionStatistics> statistics) {
        public static final Data EMPTY = new Data(List.of(), Map.of());
    }

    public Map<TrainKey, Data> enrich(List<Candidate> candidates, ZonedDateTime now) {
        Map<TrainKey, Vehicle> vehicles = new LinkedHashMap<>();
        Set<TrainKey> fetchable = new HashSet<>();
        for (var candidate : candidates) {
            Vehicle vehicle = candidate.vehicle();
            if (vehicle == null || "BUS".equalsIgnoreCase(vehicle.getType())) {
                continue;
            }

            TrainKey key = TrainKey.from(vehicle);
            vehicles.putIfAbsent(key, vehicle);
            if (inFetchWindow(candidate.departure(), now)) {
                fetchable.add(key);
            }
        }

        try (var ignored = waitTime.time()) {
            return loadTimetableData(vehicles, fetchable, now.toLocalDate());
        }
    }

    private Map<TrainKey, Data> loadTimetableData(Map<TrainKey, Vehicle> vehicles, Set<TrainKey> fetchable,
                                                  LocalDate today) {
        var actual = new HashMap<TrainKey, List<TrainComposition>>();
        var pending = new LinkedHashMap<TrainKey, CompletableFuture<List<TrainComposition>>>();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ENRICHMENT_WAIT_MILLIS);
        vehicles.forEach((key, vehicle) -> {
            var cached = cached(vehicle);
            actual.put(key, cached);
            if (!cached.isEmpty()) {
                cacheHits.mark();
            } else {
                cacheMisses.mark();
                if (fetchable.contains(key)) {
                    pending.put(key, startFetch(key, vehicle, deadline));
                }
            }
        });
        var baselines = new HashMap<TrainKey, Map<SegmentKey, CompositionStatistics>>();
        vehicles.forEach((key, vehicle) -> baselines.put(key, statistics(vehicle, today)));
        pending.forEach((key, future) -> actual.put(key, await(future, deadline)));
        var data = new HashMap<TrainKey, Data>();
        vehicles.keySet().forEach(key -> data.put(key, new Data(actual.get(key), baselines.get(key))));
        return data;
    }

    static boolean inFetchWindow(LocalDateTime scheduled, ZonedDateTime now) {
        if (scheduled == null) {
            return false;
        }

        var departure = scheduled.atZone(BRUSSELS).toInstant();
        return !departure.isBefore(now.toInstant()) && !departure.isAfter(now.plusHours(8).toInstant());
    }

    private CompletableFuture<List<TrainComposition>> startFetch(TrainKey key, Vehicle vehicle, long deadline) {
        var task = new CompletableFuture<List<TrainComposition>>();
        var existing = inFlight.putIfAbsent(key, task);
        if (existing != null) {
            return existing;
        }

        try {
            workers.execute(() -> runFetch(key, vehicle, task, deadline));
        } catch (RejectedExecutionException e) {
            task.complete(List.of());
            inFlight.remove(key, task);
        }
        return task;
    }

    private void runFetch(TrainKey key, Vehicle vehicle, CompletableFuture<List<TrainComposition>> task, long deadline) {
        try {
            if (System.nanoTime() >= deadline) {
                task.complete(List.of());
                return;
            }
            fetches.mark();
            task.complete(fetch(vehicle));
        } catch (RuntimeException | ExecutionException e) {
            log.debug("Composition enrichment unavailable for {}", key, e);
            task.complete(List.of());
        } finally {
            inFlight.remove(key, task);
        }
    }

    private static List<TrainComposition> await(CompletableFuture<List<TrainComposition>> future, long deadline) {
        try {
            return future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (ExecutionException | TimeoutException e) {
            return List.of();
        }
    }

    public Data getComposition(Vehicle vehicle, LocalDate today) {
        var baseline = statistics(vehicle, today);
        var actual = loadActual(vehicle, today, !baseline.isEmpty());
        if (actual.isEmpty() && baseline.isEmpty()) {
            throw new CompositionNotFoundException(vehicle.getId(), vehicle.getJourneyStartDate());
        }
        return new Data(actual, baseline);
    }

    private List<TrainComposition> loadActual(Vehicle vehicle, LocalDate today, boolean hasBaseline) {
        var actual = cached(vehicle);
        if (!actual.isEmpty()) {
            return actual;
        }

        if (vehicle.getJourneyStartDate().isBefore(today)) {
            var archived = dao.getArchivedComposition(vehicle);
            if (!archived.isEmpty()) {
                return archived;
            }
        }
        return fetchOrFallback(vehicle, hasBaseline);
    }

    private List<TrainComposition> fetchOrFallback(Vehicle vehicle, boolean hasBaseline) {
        try {
            return fetch(vehicle);
        } catch (IrailNotFoundException e) {
            log.debug("Composition unavailable for {}", TrainKey.from(vehicle), e);
        } catch (ExecutionException e) {
            if (!hasBaseline) {
                throw new InternalProcessingException("Error fetching composition", e);
            }

            log.debug("Using statistics after a composition lookup failed for {}", TrainKey.from(vehicle), e);
        } catch (IrailHttpException e) {
            if (!hasBaseline) {
                throw e;
            }

            log.debug("Using statistics after a composition lookup failed for {}", TrainKey.from(vehicle), e);
        }
        return List.of();
    }

    private List<TrainComposition> cached(Vehicle vehicle) {
        var parsed = client.getCachedComposition(vehicle);
        return parsed != null && !parsed.getSegments().isEmpty()
                ? parsed.getSegments() : dao.getComposition(vehicle, vehicle.getJourneyStartDate());
    }

    private List<TrainComposition> fetch(Vehicle vehicle) throws ExecutionException {
        var cached = cached(vehicle);
        if (!cached.isEmpty()) {
            return cached;
        }

        var result = client.getComposition(vehicle);
        if (result.getSegments().isEmpty()) {
            return List.of();
        }

        dao.storeComposition(vehicle, result);
        return result.getSegments();
    }

    private Map<SegmentKey, CompositionStatistics> statistics(Vehicle vehicle, LocalDate today) {
        try {
            return dao.getStatistics(vehicle, today);
        } catch (ExecutionException | RuntimeException e) {
            log.warn("Could not read composition history for {}", TrainKey.from(vehicle), e);
            return Map.of();
        }
    }

    public static Composition forJourney(Map<TrainKey, Data> data, Vehicle vehicle,
                                         VehicleJourneyCalls calls, VehicleJourneyCalls.Range ride) {
        if (vehicle == null) {
            return null;
        }

        var train = data.getOrDefault(TrainKey.from(vehicle), Data.EMPTY);
        var segments = segments(train, calls, ride, false);
        return segments.isEmpty() ? null : new Composition(segments);
    }

    public static List<CompositionSegment> segments(Data data, VehicleJourneyCalls journeyCalls,
                                                    VehicleJourneyCalls.Range ride, boolean detailed) {
        var segments = new LinkedHashMap<SegmentKey, CompositionSegment>();
        for (var segment : data.actual()) {
            var key = key(segment);
            if (key == null || !applicable(journeyCalls, ride, key)) {
                continue;
            }

            var units = segment.getUnits().stream().map(unit -> CompositionUnit.from(unit, detailed)).toList();
            segments.put(key, new CompositionSegment(key.fromStationId(), key.toStationId(),
                    detailed ? segment.getCompositionSource() : null, units, data.statistics().get(key)));
        }

        addStatisticsOnly(data, journeyCalls, ride, segments);
        return ordered(journeyCalls, segments);
    }

    private static void addStatisticsOnly(Data data, VehicleJourneyCalls journeyCalls, VehicleJourneyCalls.Range ride,
                                          Map<SegmentKey, CompositionSegment> segments) {
        var observed = Set.copyOf(segments.keySet());
        var unobserved = data.statistics().keySet().stream()
                .filter(key -> !observed.contains(key) && applicable(journeyCalls, ride, key))
                .filter(key -> journeyCalls.calls().isEmpty() || range(journeyCalls, key) != null)
                .filter(key -> observed.stream().noneMatch(actual -> overlaps(journeyCalls, actual, key)))
                .toList();
        for (var key : unobserved) {
            if (unobserved.stream().anyMatch(other -> !key.equals(other) && overlaps(journeyCalls, key, other))) {
                continue;
            }

            segments.put(key, new CompositionSegment(key.fromStationId(), key.toStationId(), null, null,
                    data.statistics().get(key)));
        }
    }

    public static Composition atBoundary(Data data, String stationId, boolean arrival) {
        var candidates = segments(data, new VehicleJourneyCalls(List.of()), null, false).stream()
                .filter(segment -> stationId.equals(arrival ? segment.toStationId() : segment.fromStationId()))
                .toList();
        var observed = candidates.stream().filter(segment -> segment.units() != null).toList();
        if (observed.size() == 1) {
            return new Composition(observed);
        }

        return candidates.size() == 1 ? new Composition(candidates) : null;
    }

    private static List<CompositionSegment> ordered(VehicleJourneyCalls journeyCalls, Map<SegmentKey, CompositionSegment> segments) {
        if (journeyCalls.calls().isEmpty()) {
            return List.copyOf(segments.values());
        }

        return segments.entrySet().stream()
                .sorted(Comparator.comparingInt(entry -> {
                    var range = range(journeyCalls, entry.getKey());
                    return range == null ? Integer.MAX_VALUE : range.from();
                }))
                .map(Map.Entry::getValue).toList();
    }

    private static boolean applicable(VehicleJourneyCalls journeyCalls, VehicleJourneyCalls.Range ride, SegmentKey key) {
        return ride == null || ride.overlaps(range(journeyCalls, key));
    }

    private static boolean overlaps(VehicleJourneyCalls journeyCalls, SegmentKey one, SegmentKey other) {
        var first = range(journeyCalls, one);
        return first != null && first.overlaps(range(journeyCalls, other));
    }

    private static VehicleJourneyCalls.Range range(VehicleJourneyCalls journeyCalls, SegmentKey key) {
        return journeyCalls.segment(key.fromStationId(), key.toStationId());
    }

    private static SegmentKey key(TrainComposition segment) {
        if (segment.getOrigin() == null || segment.getDestination() == null) {
            return null;
        }

        String from = stationIdOrNull(segment.getOrigin().getIrailId());
        String to = stationIdOrNull(segment.getDestination().getIrailId());
        return from == null || to == null ? null : new SegmentKey(from, to);
    }

    @PreDestroy
    void close() {
        workers.shutdownNow();
    }
}
