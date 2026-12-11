package be.irail.api.db;

import be.irail.api.config.Metrics;
import be.irail.api.dto.Vehicle;
import be.irail.api.dto.result.VehicleCompositionSearchResult;
import be.irail.api.dto.vehiclecomposition.*;
import com.codahale.metrics.Timer;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ArrayListMultimap;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * DAO for accessing train composition data.
 * Reads all compositions and linked composition unit usages starting from yesterday,
 * caches them in memory for efficient access.
 */
@Repository
public class CompositionDao {

    private static final Logger log = LogManager.getLogger(CompositionDao.class);

    private final StationsDao stationsDao;
    private final TransactionTemplate writes;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public CompositionDao(StationsDao stationsDao, PlatformTransactionManager transactionManager) {
        this.stationsDao = stationsDao;
        this.writes = new TransactionTemplate(transactionManager);
    }

    private static final ZoneId BRUSSELS = ZoneId.of("Europe/Brussels");

    private record TrainKey(String type, int number) {
        static TrainKey from(Vehicle vehicle) {
            String type = vehicle.getType().replaceFirst("(?i)^BE\\.NMBS\\.", "");
            return new TrainKey(type.toUpperCase(Locale.ROOT), vehicle.getNumber());
        }

        static TrainKey from(CompositionHistoryEntry entry) {
            return new TrainKey(entry.getJourneyType().toUpperCase(Locale.ROOT), entry.getJourneyNumber());
        }
    }

    public record SegmentKey(String fromStationId, String toStationId) {
    }

    private record DatedVehicleJourneyKey(TrainKey train, LocalDate serviceDate) {
    }

    private record StatisticsKey(TrainKey train, LocalDate serviceDate, LocalDate cutoff, long revision) {
    }

    private final Cache<StatisticsKey, Map<SegmentKey, CompositionStatistics>> statistics = CacheBuilder.newBuilder()
            .maximumSize(4000).expireAfterWrite(1, TimeUnit.HOURS).build();
    private final Map<TrainKey, Long> historyRevisions = new ConcurrentHashMap<>();
    private final Cache<DatedVehicleJourneyKey, List<TrainComposition>> recentWrites = CacheBuilder.newBuilder()
            .maximumSize(4000).expireAfterWrite(2, TimeUnit.DAYS).build();

    /**
     * Map from "journeyNumber|journeyStartDate" to list of CompositionHistory entries.
     */
    private final ArrayListMultimap<DatedVehicleJourneyKey, CompositionHistoryEntry> compositionsByJourneyKey = ArrayListMultimap.create();

    /**
     * Map from compositionHistoryId to list of CompositionUnitUsage entries.
     */
    private final ArrayListMultimap<Long, StoredCompositionUnit> unitsByCompositionId = ArrayListMultimap.create();

    /**
     * Map from uic code to list of CompositionUnitUsage entries.
     */
    private final Map<Long, StoredCompositionUnit> unitsByUicId = new HashMap<>();

    private final Timer storeCompositionTimer = Metrics.getRegistry().timer("CompositionDao, store");

    /**
     * Initializes the in-memory cache by reading compositions from yesterday onwards.
     */
    @PostConstruct
    public void initialize() {
        LocalDate yesterday = LocalDate.now(BRUSSELS).minusDays(1);

        // Read all historicCompositions with journey_start_date >= yesterday
        List<CompositionHistoryEntry> historicCompositions = entityManager.createQuery(
                "SELECT c FROM CompositionHistoryEntry c WHERE c.journeyStartDate >= :startDate",
                CompositionHistoryEntry.class
        ).setParameter("startDate", yesterday).getResultList();

        historicCompositions.forEach(c -> compositionsByJourneyKey.put(
                new DatedVehicleJourneyKey(TrainKey.from(c), c.getJourneyStartDate()), c));

        List<StoredCompositionUnit> storedCompositionUnits = entityManager.createQuery("SELECT u FROM StoredCompositionUnit u", StoredCompositionUnit.class).getResultList();
        unitsByUicId.putAll(storedCompositionUnits.stream().collect(Collectors.toMap(StoredCompositionUnit::getUicCode, u -> u)));

        // Read all usages for the relevant composition IDs
        List<Long> compositionIds = historicCompositions.stream().map(CompositionHistoryEntry::getId).toList();
        if (!compositionIds.isEmpty()) {
            List<CompositionUnitUsage> usages = entityManager.createQuery(
                    "SELECT u FROM CompositionUnitUsage u WHERE u.id.historicCompositionId IN :ids",
                    CompositionUnitUsage.class
            ).setParameter("ids", compositionIds).getResultList();

            usages.stream().sorted(Comparator.comparingInt(CompositionUnitUsage::getPosition))
                    .forEach(usage -> {
                        Long compositionId = usage.getId().getHistoricCompositionId();
                        unitsByCompositionId.put(compositionId, unitsByUicId.get(usage.getId().getUicCode()));
                    });
        }
    }

    /**
     * Gets the composition for a specific journey.
     *
     * @param vehicle          the vehicle to search
     * @param journeyStartDate the start date of the journey
     * @return the composition result containing history and unit usages, or null if not found
     */
    public List<TrainComposition> getComposition(Vehicle vehicle, LocalDate journeyStartDate) {
        var key = new DatedVehicleJourneyKey(TrainKey.from(vehicle), journeyStartDate);
        var written = recentWrites.getIfPresent(key);
        if (written != null) {
            return written;
        }
        return toCompositions(vehicle, compositionsByJourneyKey.get(key), unitsByCompositionId);
    }

    /**
     * Reads archived units for an explicit composition lookup.
     */
    public List<TrainComposition> getArchivedComposition(Vehicle vehicle) {
        TrainKey train = TrainKey.from(vehicle);
        List<CompositionHistoryEntry> entries = entityManager.createQuery("""
                        SELECT c FROM CompositionHistoryEntry c
                        WHERE c.journeyNumber = :number AND c.journeyType = :type AND c.journeyStartDate = :date
                        """, CompositionHistoryEntry.class)
                .setParameter("number", train.number()).setParameter("type", train.type())
                .setParameter("date", vehicle.getJourneyStartDate()).getResultList();
        if (entries.isEmpty()) {
            return List.of();
        }
        var units = ArrayListMultimap.<Long, StoredCompositionUnit>create();
        entityManager.createQuery("""
                        SELECT u.id.historicCompositionId, material
                        FROM CompositionUnitUsage u, StoredCompositionUnit material
                        WHERE u.id.historicCompositionId IN :ids AND material.uicCode = u.id.uicCode
                        ORDER BY u.position
                        """, Object[].class)
                .setParameter("ids", entries.stream().map(CompositionHistoryEntry::getId).toList())
                .getResultList().forEach(row -> units.put((Long) row[0], (StoredCompositionUnit) row[1]));
        return toCompositions(vehicle, entries, units);
    }

    private List<TrainComposition> toCompositions(Vehicle vehicle, List<CompositionHistoryEntry> compositions,
                                                  ArrayListMultimap<Long, StoredCompositionUnit> unitsByEntry) {
        List<TrainComposition> results = new ArrayList<>();
        for (CompositionHistoryEntry composition : compositions) {
            Station origin = stationsDao.getStationFromId(composition.getFromStationId());
            Station destination = stationsDao.getStationFromId(composition.getToStationId());
            List<StoredCompositionUnit> units = unitsByEntry.get(composition.getId());
            if (origin == null || destination == null || units.isEmpty() || units.contains(null)) {
                continue;
            }
            TrainComposition result = new TrainComposition(vehicle, origin, destination, "Cache",
                    units.stream().map(this::convertUnit).toList());
            fixOrientation(result);
            results.add(result);
        }

        return results;
    }

    public Map<SegmentKey, CompositionStatistics> getStatistics(Vehicle vehicle, LocalDate today)
            throws ExecutionException {
        var serviceDate = vehicle.getJourneyStartDate();
        if (CompositionStatistics.isHoliday(serviceDate)) {
            return Map.of();
        }
        var cutoff = serviceDate.isBefore(today) ? serviceDate : today;
        var train = TrainKey.from(vehicle);
        var key = new StatisticsKey(train, serviceDate, cutoff, historyRevisions.getOrDefault(train, 0L));
        return statistics.get(key, () -> loadStatistics(key));
    }

    private Map<SegmentKey, CompositionStatistics> loadStatistics(StatisticsKey key) {
        var countsBySegment = new HashMap<SegmentKey, Map<LocalDate, Integer>>();
        var rows = entityManager.createQuery("""
                        SELECT c FROM CompositionHistoryEntry c
                        WHERE c.journeyNumber = :number AND c.journeyType = :type
                            AND c.journeyStartDate >= :start AND c.journeyStartDate < :end
                            AND c.passengerUnitCount > 0
                        ORDER BY c.id DESC
                        """, CompositionHistoryEntry.class)
                .setParameter("number", key.train().number()).setParameter("type", key.train().type())
                .setParameter("start", key.cutoff().minusWeeks(8)).setParameter("end", key.cutoff()).getResultList();
        for (var row : rows) {
            if (!CompositionStatistics.includes(key.serviceDate(), key.cutoff(), row.getJourneyStartDate())) {
                continue;
            }
            var segment = historicalSegment(row);
            if (segment == null) {
                continue;
            }
            countsBySegment.computeIfAbsent(segment, ignored -> new HashMap<>())
                    .putIfAbsent(row.getJourneyStartDate(), row.getPassengerUnitCount());
        }
        return countsBySegment.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey, entry -> CompositionStatistics.fromCounts(List.copyOf(entry.getValue().values()))));
    }

    private static SegmentKey historicalSegment(CompositionHistoryEntry entry) {
        String from = canonicalHistoricalId(entry.getFromStationId());
        String to = canonicalHistoricalId(entry.getToStationId());
        return from == null || to == null ? null : new SegmentKey(from, to);
    }

    private static String canonicalHistoricalId(String id) {
        if (id.matches("[0-9]{7}")) {
            return "00" + id;
        }
        return id.matches("[0-9]{9}") ? id : null;
    }

    public synchronized void storeComposition(Vehicle vehicle, VehicleCompositionSearchResult result) {
        try (var _ = storeCompositionTimer.time()) {
            log.debug("Storing composition for vehicle {} with {} segments", vehicle.getId(), result.getSegments().size());
            boolean inserted = Boolean.TRUE.equals(writes.execute(status -> {
                boolean changed = false;
                for (TrainComposition segment : result.getSegments()) {
                    changed |= storeCompositionSegment(segment);
                }
                return changed;
            }));
            if (inserted) {
                TrainKey train = TrainKey.from(vehicle);
                recentWrites.put(new DatedVehicleJourneyKey(train, vehicle.getJourneyStartDate()),
                        List.copyOf(result.getSegments()));
                historyRevisions.merge(train, 1L, Long::sum);
            }
        } catch (RuntimeException e) {
            log.error("Failed to store composition for vehicle {}: {}", vehicle.getId(), e.getMessage(), e);
        }
    }

    private boolean storeCompositionSegment(TrainComposition segment) {
        if (segment.getOrigin() == null || segment.getDestination() == null || segment.getUnits().isEmpty()) {
            return false;
        }
        boolean isAnyUnitMissingId = segment.getUnits().stream().anyMatch(unit ->
                !(unit instanceof TrainCompositionUnitWithId identified) || identified.getUicCode() <= 0);
        if (isAnyUnitMissingId) {
            log.warn("Composition segment {} has usages with missing IDs, ignoring. Contained {} usages.",
                    segment.getCompositionSource() + " " + segment.getOrigin().getName() + "-" + segment.getDestination().getName(),
                    segment.getLength());
            return false;
        }

        CompositionHistoryEntry compositionHistoryEntry = convertTrainComposition(segment);
        if (alreadyStored(compositionHistoryEntry)) {
            return false;
        }
        entityManager.persist(compositionHistoryEntry);

        storeUnits(segment, compositionHistoryEntry.getId());
        return true;
    }

    private void storeUnits(TrainComposition segment, Long compositionId) {
        List<CompositionUnitUsage> usages = new ArrayList<>();
        var segmentUnits = segment.getUnits();
        for (int i = 0; i < segmentUnits.size(); i++) {
            TrainCompositionUnit apiUnit = segmentUnits.get(i);
            long uicCode = ((TrainCompositionUnitWithId) apiUnit).getUicCode();
            if (!unitsByUicId.containsKey(uicCode) && entityManager.find(StoredCompositionUnit.class, uicCode) == null) {
                log.info("Unit {} not found in database, inserting...", uicCode);
                StoredCompositionUnit unit = convertUnit((TrainCompositionUnitWithId) apiUnit);
                entityManager.persist(unit);
            }

            CompositionUnitUsage compositionUnitUsage = new CompositionUnitUsage(compositionId, uicCode, i);
            usages.add(compositionUnitUsage);
        }
        usages.forEach(entityManager::persist);
    }

    private boolean alreadyStored(CompositionHistoryEntry entry) {
        return !entityManager.createQuery("""
                        SELECT c.id FROM CompositionHistoryEntry c
                        WHERE c.journeyType = :type AND c.journeyNumber = :number AND c.journeyStartDate = :date
                            AND c.fromStationId = :origin AND c.toStationId = :destination
                        """, Long.class)
                .setParameter("type", entry.getJourneyType()).setParameter("number", entry.getJourneyNumber())
                .setParameter("date", entry.getJourneyStartDate()).setParameter("origin", entry.getFromStationId())
                .setParameter("destination", entry.getToStationId()).setMaxResults(1).getResultList().isEmpty();
    }

    private CompositionHistoryEntry convertTrainComposition(TrainComposition trainComposition) {
        CompositionHistoryEntry entry = new CompositionHistoryEntry();
        TrainKey train = TrainKey.from(trainComposition.getVehicle());
        entry.setJourneyType(train.type());
        entry.setJourneyNumber(train.number());
        entry.setFromStationId(trainComposition.getOrigin().getIrailId());
        entry.setToStationId(trainComposition.getDestination().getIrailId());
        entry.setJourneyStartDate(trainComposition.getVehicle().getJourneyStartDate());
        entry.setPassengerUnitCount((int) trainComposition.getUnits().stream()
                .filter(unit -> unit.getSeatsSecondClass() + unit.getSeatsFirstClass() > 0)
                .count());
        entry.setPrimaryMaterialType(trainComposition.getPrimarySubType());
        return entry;
    }

    private StoredCompositionUnit convertUnit(TrainCompositionUnitWithId apiUnit) {
        StoredCompositionUnit storedUnit = new StoredCompositionUnit();
        storedUnit.setUicCode(apiUnit.getUicCode());
        storedUnit.setMaterialTypeName(apiUnit.getMaterialType().getParentType());
        storedUnit.setMaterialSubtypeName(apiUnit.getMaterialType().getSubType());
        storedUnit.setMaterialNumber(apiUnit.getMaterialNumber());
        storedUnit.setHasToilet(apiUnit.hasToilet());
        storedUnit.setHasAirco(apiUnit.hasAirco());
        storedUnit.setSeatsFirstClass((short) apiUnit.getSeatsFirstClass());
        storedUnit.setSeatsSecondClass((short) apiUnit.getSeatsSecondClass());
        storedUnit.setHasBikeSection(apiUnit.hasBikeSection());
        storedUnit.setHasPrmSection(apiUnit.hasPrmSection());
        storedUnit.setHasPrmToilet(apiUnit.hasPrmToilet());
        return storedUnit;
    }

    private TrainCompositionUnit convertUnit(StoredCompositionUnit dbUnit) {
        RollingMaterialType materialType = new RollingMaterialType(
                dbUnit.getMaterialTypeName(),
                dbUnit.getMaterialSubtypeName()
        );

        TrainCompositionUnitWithId unit = new TrainCompositionUnitWithId(materialType);
        unit.setUicCode(dbUnit.getUicCode());
        unit.setMaterialNumber(dbUnit.getMaterialNumber());
        unit.setHasToilet(dbUnit.isHasToilet())
                .setHasPrmToilet(dbUnit.hasPrmToilet())
                .setHasAirco(dbUnit.isHasAirco())
                .setSeatsFirstClass(dbUnit.getSeatsFirstClass() != null ? dbUnit.getSeatsFirstClass() : 0)
                .setSeatsSecondClass(dbUnit.getSeatsSecondClass() != null ? dbUnit.getSeatsSecondClass() : 0)
                .setHasPrmSection(dbUnit.isHasPrmSection())
                .setHasBikeSection(dbUnit.isHasBikeSection());

        return unit;
    }

    private static void fixOrientation(TrainComposition result) {
        for (int i = 1; i < result.getUnits().size() - 1; i++) {
            TrainCompositionUnit unit = result.getUnits().get(i);
            TrainCompositionUnit nextUnit = result.getUnits().get(i + 1);

            if (nextUnit.getTractionPosition() > unit.getTractionPosition()
                    || endsMultipleUnit(unit, nextUnit)
                    || (unit.hasSteeringCabin() && nextUnit.hasSteeringCabin())) {
                unit.getMaterialType().setOrientation(RollingMaterialOrientation.RIGHT);
            }
        }
        result.getUnits().getLast().getMaterialType().setOrientation(RollingMaterialOrientation.RIGHT);
    }

    private static boolean endsMultipleUnit(TrainCompositionUnit unit, TrainCompositionUnit nextUnit) {
        if (!unit.isMultipleUnitMotorCar()) {
            return false;
        }
        String type = unit.getMaterialType().getSubType();
        String nextType = nextUnit.getMaterialType().getSubType();
        return !type.isEmpty() && !nextType.isEmpty() && Math.abs(nextType.charAt(0) - type.charAt(0)) > 1;
    }
}
