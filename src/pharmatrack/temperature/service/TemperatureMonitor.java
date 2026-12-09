package pharmatrack.temperature.service;

import pharmatrack.common.util.IdGenerator;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public class TemperatureMonitor {
    public static final double MIN_PHYSICAL_SENSOR_TEMP = -200.0;
    public static final double MAX_PHYSICAL_SENSOR_TEMP = 150.0;

    private final InMemoryDataStore dataStore;
    private final CrateService crateService;
    private final SensorService sensorService;
    private final ProductBatchService batchService;
    private final ProductService productService;
    private final TemperaturePolicyService policyService;
    private final ExcursionDetector excursionDetector;
    private SensorHealthMonitor sensorHealthMonitor;

    private final ConcurrentHashMap<String, TemperatureStatus> currentCrateStatus = new ConcurrentHashMap<>();
    private final List<Consumer<TemperatureExcursion>> excursionListeners = new CopyOnWriteArrayList<>();

    public TemperatureMonitor(InMemoryDataStore dataStore, CrateService crateService, SensorService sensorService, ProductBatchService batchService, ProductService productService, TemperaturePolicyService policyService,
     ExcursionDetector excursionDetector) {
        this(dataStore, crateService, sensorService, batchService, productService, policyService, excursionDetector, null);
    }

    public TemperatureMonitor(InMemoryDataStore dataStore, CrateService crateService, SensorService sensorService, ProductBatchService batchService, ProductService productService, TemperaturePolicyService policyService,
     ExcursionDetector excursionDetector, SensorHealthMonitor sensorHealthMonitor) {
        this.dataStore = dataStore;
        this.crateService = crateService;
        this.sensorService = sensorService;
        this.batchService = batchService;
        this.productService = productService;
        this.policyService = policyService;
        this.excursionDetector = excursionDetector;
        this.sensorHealthMonitor = sensorHealthMonitor;
    }

    public void setSensorHealthMonitor(SensorHealthMonitor sensorHealthMonitor) {
        this.sensorHealthMonitor = sensorHealthMonitor;
    }

    public void addExcursionListener(Consumer<TemperatureExcursion> listener) {
        if (listener != null) {
            excursionListeners.add(listener);
        }
    }

    /**
     * Processes a raw string payload from a sensor, validating format before numeric temperature evaluation.
     */
    public TemperatureReading processRawReading(String sensorId, String crateId, String rawPayload, LocalDateTime timestamp) {
        LocalDateTime ts = timestamp != null ? timestamp : LocalDateTime.now();
        if (rawPayload == null || rawPayload.trim().isEmpty()) {
            return recordInvalidReading(sensorId, crateId, Double.NaN, "NULL_OR_EMPTY", ts);
        }
        String trimmed = rawPayload.trim();
        try {
            double parsed = Double.parseDouble(trimmed);
            if (!isValidSensorNumericValue(parsed)) {
                return recordInvalidReading(sensorId, crateId, Double.NaN, trimmed, ts);
            }
            return processReading(sensorId, crateId, parsed, ts);
        } catch (NumberFormatException ex) {
            return recordInvalidReading(sensorId, crateId, Double.NaN, trimmed, ts);
        }
    }

    public boolean isValidSensorNumericValue(double temperature) {
        return Double.isFinite(temperature)
                && temperature >= MIN_PHYSICAL_SENSOR_TEMP
                && temperature <= MAX_PHYSICAL_SENSOR_TEMP;
    }

    public TemperatureReading processReading(String sensorId, String crateId, double temperature, LocalDateTime timestamp) {
        if (timestamp == null) {
            timestamp = LocalDateTime.now();
        }

        if (!isValidSensorNumericValue(temperature)) {
            return recordInvalidReading(sensorId, crateId, temperature, String.valueOf(temperature), timestamp);
        }

        Sensor sensor = sensorService.findSensorById(sensorId).orElse(null);
        if (sensor != null) {
            if (sensor.getStatus() == SensorStatus.FAULTY) {
                TemperatureReading unavailable = new TemperatureReading(
                        IdGenerator.nextId("RDG"), sensorId, crateId, timestamp, temperature,
                        TemperatureStatus.SENSOR_UNAVAILABLE, String.valueOf(temperature));
                dataStore.getReadings().add(unavailable);
                return unavailable;
            }
            if (sensorHealthMonitor != null) {
                sensorHealthMonitor.reportValidCommunication(sensorId, timestamp);
            } else {
                sensor.recordReading(timestamp);
            }
            sensor.setLastReadingTime(timestamp);
        }

        Crate crate = crateService.findCrateById(crateId).orElse(null);
        if (crate == null) {
            TemperatureReading invalidReading = new TemperatureReading(IdGenerator.nextId("RDG"), sensorId, crateId, timestamp, temperature, TemperatureStatus.INVALID_READING);
            dataStore.getReadings().add(invalidReading);
            return invalidReading;
        }

        String batchId = null;
        String shipmentId = crate.getCurrentShipmentId();
        String tripId = crate.getCurrentTripId();
        TemperaturePolicy policy = null;

        if (shipmentId != null && dataStore.getShipments().containsKey(shipmentId)) {
            var shipment = dataStore.getShipments().get(shipmentId);
            batchId = shipment.getBatchId();
            if (shipment.getProductId() != null) {
                var product = productService.findProductById(shipment.getProductId()).orElse(null);
                if (product != null) {
                    policy = policyService.findPolicyById(product.getPolicyId()).orElse(null);
                }
            }
        }

        if (policy == null) {
            policy = new TemperaturePolicy("DEFAULT-" + crate.getCrateId(), "Crate Native Range",
                    crate.getMinTempCapability(), crate.getMaxTempCapability(), "Operating capability");
        }

        TemperatureStatus tempStatus = excursionDetector.evaluateReading(temperature, policy);
        currentCrateStatus.put(crateId, tempStatus);

        TemperatureReading reading = new TemperatureReading(IdGenerator.nextId("RDG"), sensorId, crateId, timestamp, temperature, tempStatus);
        dataStore.getReadings().add(reading);

        Optional<TemperatureExcursion> excursionOpt = excursionDetector.checkAndRecordExcursion(
                crateId, sensorId, batchId, shipmentId, tripId, temperature, policy, timestamp);

        excursionOpt.ifPresent(excursion -> {
            for (Consumer<TemperatureExcursion> listener : excursionListeners) {
                try {
                    listener.accept(excursion);
                } catch (Exception ignored) {
                }
            }
        });

        return reading;
    }

    private TemperatureReading recordInvalidReading(String sensorId, String crateId, double temperature, String rawValue, LocalDateTime timestamp) {
        TemperatureReading invalidReading = new TemperatureReading(
                IdGenerator.nextId("RDG"), sensorId, crateId, timestamp, temperature,
                TemperatureStatus.INVALID_READING, rawValue);
        dataStore.getReadings().add(invalidReading);
        if (crateId != null) {
            currentCrateStatus.put(crateId, TemperatureStatus.INVALID_READING);
        }
        if (sensorHealthMonitor != null) {
            sensorHealthMonitor.reportInvalidOutput(sensorId, rawValue, timestamp);
        }
        return invalidReading;
    }

    public TemperatureStatus getCurrentCrateStatus(String crateId) {
        return currentCrateStatus.getOrDefault(crateId, TemperatureStatus.NORMAL);
    }
}
