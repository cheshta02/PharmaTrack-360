package pharmatrack.temperature.service;

import pharmatrack.common.exception.ValidationException;
import pharmatrack.common.util.IdGenerator;
import pharmatrack.logistics.model.Shipment;
import pharmatrack.logistics.model.ShipmentEvent;
import pharmatrack.logistics.model.ShipmentStatus;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.Crate;
import pharmatrack.temperature.model.Sensor;
import pharmatrack.temperature.model.SensorFaultCategory;
import pharmatrack.temperature.model.SensorFaultEvent;
import pharmatrack.temperature.model.SensorStatus;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Consumer;

public class SensorHealthMonitor {
    public static final int DEFAULT_INVALID_OUTPUT_THRESHOLD = 3;

    private final InMemoryDataStore dataStore;
    private int invalidOutputThreshold = DEFAULT_INVALID_OUTPUT_THRESHOLD;
    private Consumer<SensorFaultEvent> faultPersistenceHook;
    private Consumer<ShipmentEvent> eventPersistenceHook;
    private Consumer<Shipment> shipmentPersistenceHook;
    private Consumer<Sensor> sensorPersistenceHook;

    public SensorHealthMonitor(InMemoryDataStore dataStore) {
        this.dataStore = dataStore;
    }

    public int getInvalidOutputThreshold() {
        return invalidOutputThreshold;
    }

    public void setInvalidOutputThreshold(int invalidOutputThreshold) {
        if (invalidOutputThreshold < 1) {
            throw new ValidationException("Invalid output threshold must be at least 1.");
        }
        this.invalidOutputThreshold = invalidOutputThreshold;
    }

    public void setPersistenceHooks(
            Consumer<SensorFaultEvent> faultHook,
            Consumer<ShipmentEvent> eventHook,
            Consumer<Shipment> shipmentHook,
            Consumer<Sensor> sensorHook) {
        this.faultPersistenceHook = faultHook;
        this.eventPersistenceHook = eventHook;
        this.shipmentPersistenceHook = shipmentHook;
        this.sensorPersistenceHook = sensorHook;
    }

    public synchronized void evaluateAllSensors() {
        LocalDateTime now = LocalDateTime.now();
        for (Sensor sensor : dataStore.getSensors().values()) {
            evaluateSensorHealth(sensor, now);
        }
    }

    public synchronized void evaluateSensorHealth(Sensor sensor, LocalDateTime evaluationTime) {
        if (sensor == null) return;
        LocalDateTime evalTime = evaluationTime != null ? evaluationTime : LocalDateTime.now();

        // Explicitly FAULTY sensors must not be overwritten automatically
        if (sensor.getStatus() == SensorStatus.FAULTY) {
            ensureUnresolvedFaultRecorded(sensor, SensorFaultCategory.HARDWARE_FAULT,
                    "Sensor " + sensor.getSensorId() + " is in FAULTY state awaiting maintenance reset.", evalTime);
            return;
        }

        LocalDateTime lastComm = sensor.getLastHeartbeatTime();
        if (lastComm == null) {
            if (sensor.getStatus() != SensorStatus.INACTIVE) {
                sensor.setStatus(SensorStatus.INACTIVE);
                persistSensor(sensor);
            }
            raiseSensorFault(sensor, SensorFaultCategory.COMMUNICATION_LOSS,
                    "No heartbeat timestamp recorded for sensor " + sensor.getSensorId() + ".", evalTime);
            return;
        }

        long secondsElapsed = Math.max(0, Duration.between(lastComm, evalTime).getSeconds());
        if (secondsElapsed > sensor.getTimeoutSeconds()) {
            if (sensor.getStatus() != SensorStatus.INACTIVE) {
                sensor.setStatus(SensorStatus.INACTIVE);
                persistSensor(sensor);
            }
            raiseSensorFault(sensor, SensorFaultCategory.COMMUNICATION_LOSS,
                    String.format("Sensor %s heartbeat timed out (%ds elapsed > %ds threshold).",
                            sensor.getSensorId(), secondsElapsed, sensor.getTimeoutSeconds()),
                    evalTime);
        } else if (sensor.getStatus() == SensorStatus.INACTIVE) {
            recoverFromInactive(sensor, evalTime);
        }
    }

    /**
     * Called when valid communication (heartbeat or valid reading) arrives for a sensor.
     */
    public synchronized void reportValidCommunication(String sensorId, LocalDateTime timestamp) {
        Sensor sensor = dataStore.getSensors().get(sensorId);
        if (sensor == null) return;
        LocalDateTime ts = timestamp != null ? timestamp : LocalDateTime.now();

        if (sensor.getStatus() == SensorStatus.FAULTY) {
            // Explicitly FAULTY sensors require a maintenance reset before returning to ACTIVE
            return;
        }

        boolean wasInactive = (sensor.getStatus() == SensorStatus.INACTIVE);
        sensor.recordHeartbeat(ts);
        sensor.resetInvalidReadings();
        persistSensor(sensor);

        if (wasInactive) {
            recoverFromInactive(sensor, ts);
        }
    }

    /**
     * Called when a sensor produces null, non-finite, malformed, or physically impossible output.
     */
    public synchronized void reportInvalidOutput(String sensorId, String rawDetail, LocalDateTime timestamp) {
        Sensor sensor = dataStore.getSensors().get(sensorId);
        if (sensor == null) return;
        LocalDateTime ts = timestamp != null ? timestamp : LocalDateTime.now();

        int count = sensor.incrementInvalidReadings();
        persistSensor(sensor);

        if (sensor.getStatus() == SensorStatus.FAULTY) {
            return;
        }

        if (count >= invalidOutputThreshold) {
            sensor.setStatus(SensorStatus.FAULTY);
            persistSensor(sensor);
            raiseSensorFault(sensor, SensorFaultCategory.REPEATED_INVALID_OUTPUT,
                    String.format("Sensor %s declared FAULTY after %d consecutive invalid outputs (latest: %s).",
                            sensorId, count, rawDetail != null ? rawDetail : "MALFORMED"),
                    ts);
        } else {
            raiseSensorFault(sensor, SensorFaultCategory.INVALID_OUTPUT,
                    String.format("Sensor %s produced invalid output (%d/%d before FAULTY): %s",
                            sensorId, count, invalidOutputThreshold, rawDetail != null ? rawDetail : "MALFORMED"),
                    ts);
        }
    }

    public synchronized void markSensorFaulty(String sensorId, String reason) {
        Sensor sensor = dataStore.getSensors().get(sensorId);
        if (sensor == null) {
            throw new ValidationException("Sensor " + sensorId + " not found.");
        }
        LocalDateTime now = LocalDateTime.now();
        sensor.setStatus(SensorStatus.FAULTY);
        persistSensor(sensor);

        String desc = (reason == null || reason.trim().isEmpty())
                ? "Sensor " + sensorId + " explicitly marked FAULTY due to hardware malfunction."
                : reason.trim();
        raiseSensorFault(sensor, SensorFaultCategory.HARDWARE_FAULT, desc, now);
    }

    /**
     * Maintenance reset action required for FAULTY sensors (also works for INACTIVE sensors).
     * Does NOT automatically clear inspection flags on affected shipments.
     */
    public synchronized void resetFaultySensor(String sensorId, String operatorName, String maintenanceNote) {
        Sensor sensor = dataStore.getSensors().get(sensorId);
        if (sensor == null) {
            throw new ValidationException("Sensor " + sensorId + " not found.");
        }
        LocalDateTime now = LocalDateTime.now();
        SensorStatus prevStatus = sensor.getStatus();
        sensor.setStatus(SensorStatus.ACTIVE);
        sensor.setLastHeartbeatTime(now);
        sensor.resetInvalidReadings();
        persistSensor(sensor);

        String note = (maintenanceNote == null || maintenanceNote.trim().isEmpty())
                ? "Maintenance reset by " + (operatorName != null ? operatorName : "Technician")
                : maintenanceNote.trim();

        for (SensorFaultEvent fault : dataStore.getSensorFaultEvents()) {
            if (sensorId.equals(fault.getSensorId()) && !fault.isResolved()) {
                fault.resolve(note);
                persistFault(fault);
            }
        }

        if (prevStatus != SensorStatus.ACTIVE) {
            Crate crate = resolveAssociatedCrate(sensor);
            String crateId = crate != null ? crate.getCrateId() : sensor.getCrateId();
            Shipment affected = resolveAffectedActiveShipment(crate);
            String shipmentId = affected != null ? affected.getShipmentId() : null;
            String tripId = affected != null ? affected.getAssignedTripId() : (crate != null ? crate.getCurrentTripId() : null);

            ShipmentEvent evt = new ShipmentEvent(
                    IdGenerator.nextId("EVT"),
                    "SensorRecoveredEvent",
                    shipmentId,
                    tripId,
                    crateId,
                    now,
                    String.format("Sensor %s reset from %s to ACTIVE after maintenance (%s).%s",
                            sensorId, prevStatus, note,
                            (affected != null && affected.isInspectionRequired())
                                    ? " Shipment " + shipmentId + " remains flagged for inspection until acknowledged."
                                    : "")
            );
            recordSystemEvent(evt);
        }
    }

    /**
     * Operator reviews and acknowledges a sensor fault (and optionally clears the shipment inspection flag).
     */
    public synchronized SensorFaultEvent acknowledgeFault(String faultId, String operatorName, boolean clearShipmentInspection) {
        SensorFaultEvent target = dataStore.getSensorFaultEvents().stream()
                .filter(f -> f.getFaultId().equals(faultId))
                .findFirst()
                .orElseThrow(() -> new ValidationException("Sensor fault " + faultId + " not found."));

        target.acknowledge(operatorName);
        if (clearShipmentInspection && !target.isResolved()) {
            Sensor sensor = dataStore.getSensors().get(target.getSensorId());
            if (sensor != null && sensor.getStatus() == SensorStatus.ACTIVE) {
                target.resolve("Acknowledged and reviewed by " + target.getAcknowledgedBy());
            }
        }
        persistFault(target);

        if (clearShipmentInspection && target.getShipmentId() != null) {
            Shipment shipment = dataStore.getShipments().get(target.getShipmentId());
            if (shipment != null) {
                boolean hasOtherUnacknowledged = dataStore.getSensorFaultEvents().stream()
                        .anyMatch(f -> !f.getFaultId().equals(faultId)
                                && target.getShipmentId().equals(f.getShipmentId())
                                && !f.isAcknowledged());
                if (!hasOtherUnacknowledged) {
                    shipment.setInspectionRequired(false);
                    shipment.setInspectionReason("Reviewed & cleared by " + target.getAcknowledgedBy() + " (Fault " + faultId + ")");
                    persistShipment(shipment);
                }
            }
        }

        ShipmentEvent evt = new ShipmentEvent(
                IdGenerator.nextId("EVT"),
                "SensorFaultAcknowledgedEvent",
                target.getShipmentId(),
                target.getTripId(),
                target.getCrateId(),
                String.format("Sensor fault %s (%s on %s) acknowledged by %s.%s",
                        faultId, target.getFaultCategory(), target.getSensorId(), target.getAcknowledgedBy(),
                        clearShipmentInspection && target.getShipmentId() != null
                                ? " Shipment inspection flag reviewed." : "")
        );
        recordSystemEvent(evt);
        return target;
    }

    private void recoverFromInactive(Sensor sensor, LocalDateTime recoveryTime) {
        sensor.setStatus(SensorStatus.ACTIVE);
        sensor.resetInvalidReadings();
        persistSensor(sensor);

        for (SensorFaultEvent fault : dataStore.getSensorFaultEvents()) {
            if (sensor.getSensorId().equals(fault.getSensorId())
                    && !fault.isResolved()
                    && (fault.getFaultCategory() == SensorFaultCategory.COMMUNICATION_LOSS
                        || fault.getFaultCategory() == SensorFaultCategory.INVALID_OUTPUT)) {
                fault.resolve("Communication restored automatically at " + recoveryTime);
                persistFault(fault);
            }
        }

        Crate crate = resolveAssociatedCrate(sensor);
        String crateId = crate != null ? crate.getCrateId() : sensor.getCrateId();
        Shipment affected = resolveAffectedActiveShipment(crate);
        String shipmentId = affected != null ? affected.getShipmentId() : null;
        String tripId = affected != null ? affected.getAssignedTripId() : (crate != null ? crate.getCurrentTripId() : null);

        ShipmentEvent evt = new ShipmentEvent(
                IdGenerator.nextId("EVT"),
                "SensorRecoveredEvent",
                shipmentId,
                tripId,
                crateId,
                recoveryTime,
                String.format("Sensor %s communication recovered -> ACTIVE (Crate: %s).%s",
                        sensor.getSensorId(),
                        crateId != null ? crateId : "Unassigned",
                        (affected != null && affected.isInspectionRequired())
                                ? " Shipment " + shipmentId + " retains inspection-required flag until reviewed."
                                : "")
        );
        recordSystemEvent(evt);
    }

    private void ensureUnresolvedFaultRecorded(Sensor sensor, SensorFaultCategory defaultCategory, String desc, LocalDateTime when) {
        boolean hasUnresolved = dataStore.getSensorFaultEvents().stream()
                .anyMatch(f -> sensor.getSensorId().equals(f.getSensorId()) && !f.isResolved());
        if (!hasUnresolved) {
            raiseSensorFault(sensor, defaultCategory, desc, when);
        }
    }

    private void raiseSensorFault(Sensor sensor, SensorFaultCategory category, String description, LocalDateTime when) {
        // Deduplication: do not spam repeated unresolved fault events of the same category
        boolean alreadyUnresolvedSameCategory = dataStore.getSensorFaultEvents().stream()
                .anyMatch(f -> sensor.getSensorId().equals(f.getSensorId())
                        && !f.isResolved()
                        && f.getFaultCategory() == category);
        if (alreadyUnresolvedSameCategory) {
            return;
        }

        // If transitioning from COMMUNICATION_LOSS or INVALID_OUTPUT to a severe fault (FAULTY),
        // supersede the earlier preliminary unresolved alert cleanly.
        if (category == SensorFaultCategory.REPEATED_INVALID_OUTPUT || category == SensorFaultCategory.HARDWARE_FAULT) {
            for (SensorFaultEvent prev : dataStore.getSensorFaultEvents()) {
                if (sensor.getSensorId().equals(prev.getSensorId())
                        && !prev.isResolved()
                        && (prev.getFaultCategory() == SensorFaultCategory.INVALID_OUTPUT
                            || prev.getFaultCategory() == SensorFaultCategory.COMMUNICATION_LOSS)) {
                    prev.resolve("Superseded by " + category);
                    prev.setAcknowledged(true);
                    prev.setAcknowledgedBy("System (Superseded)");
                    prev.setAcknowledgedAt(when);
                    persistFault(prev);
                }
            }
        }

        Crate crate = resolveAssociatedCrate(sensor);
        String crateId = crate != null ? crate.getCrateId() : sensor.getCrateId();
        Shipment affectedShipment = resolveAffectedActiveShipment(crate);
        String shipmentId = affectedShipment != null ? affectedShipment.getShipmentId() : null;
        String tripId = affectedShipment != null
                ? affectedShipment.getAssignedTripId()
                : (crate != null ? crate.getCurrentTripId() : null);

        if (affectedShipment != null) {
            affectedShipment.setInspectionRequired(true);
            affectedShipment.setInspectionReason(String.format("%s on Sensor %s (Crate %s)",
                    category, sensor.getSensorId(), crateId));
            persistShipment(affectedShipment);
        }

        SensorFaultEvent faultEvent = new SensorFaultEvent(
                IdGenerator.nextId("FLT"),
                sensor.getSensorId(),
                crateId,
                shipmentId,
                tripId,
                category,
                description,
                when,
                false,
                null,
                null,
                false,
                null,
                null
        );
        dataStore.addSensorFaultEvent(faultEvent);
        persistFault(faultEvent);

        String shipmentEventType = (category == SensorFaultCategory.COMMUNICATION_LOSS)
                ? "SensorCommunicationLossEvent"
                : "SensorHardwareFaultEvent";
        String auditDesc = String.format("%s | Fault %s | Sensor %s (Crate: %s, Shipment: %s, Trip: %s): %s%s",
                shipmentEventType, faultEvent.getFaultId(), sensor.getSensorId(),
                crateId != null ? crateId : "Unassigned",
                shipmentId != null ? shipmentId : "None",
                tripId != null ? tripId : "None",
                description,
                affectedShipment != null ? " -> Shipment flagged for INSPECTION." : "");

        ShipmentEvent sysEvt = new ShipmentEvent(
                IdGenerator.nextId("EVT"),
                shipmentEventType,
                shipmentId,
                tripId,
                crateId,
                when,
                auditDesc
        );
        recordSystemEvent(sysEvt);
    }

    public Crate resolveAssociatedCrate(Sensor sensor) {
        if (sensor == null) return null;
        if (sensor.getCrateId() != null && dataStore.getCrates().containsKey(sensor.getCrateId())) {
            return dataStore.getCrates().get(sensor.getCrateId());
        }
        return dataStore.getCrates().values().stream()
                .filter(c -> sensor.getSensorId().equals(c.getAssignedSensorId()))
                .findFirst()
                .orElse(null);
    }

    public Shipment resolveAffectedActiveShipment(Crate crate) {
        if (crate == null) return null;
        if (crate.getCurrentShipmentId() != null) {
            Shipment s = dataStore.getShipments().get(crate.getCurrentShipmentId());
            if (s != null && s.getStatus() != ShipmentStatus.DELIVERED && s.getStatus() != ShipmentStatus.CANCELLED) {
                return s;
            }
        }
        return dataStore.getShipments().values().stream()
                .filter(s -> s.getStatus() != ShipmentStatus.DELIVERED && s.getStatus() != ShipmentStatus.CANCELLED)
                .filter(s -> s.getAllocatedCrateIds().contains(crate.getCrateId()))
                .findFirst()
                .orElse(null);
    }

    public List<Sensor> getActiveSensors() {
        return dataStore.getSensors().values().stream().filter(s -> s.getStatus() == SensorStatus.ACTIVE).toList();
    }

    public List<Sensor> getInactiveSensors() {
        return dataStore.getSensors().values().stream().filter(s -> s.getStatus() == SensorStatus.INACTIVE).toList();
    }

    public List<Sensor> getFaultySensors() {
        return dataStore.getSensors().values().stream().filter(s -> s.getStatus() == SensorStatus.FAULTY).toList();
    }

    public List<SensorFaultEvent> getAllFaultEvents() {
        return new ArrayList<>(dataStore.getSensorFaultEvents());
    }

    public List<SensorFaultEvent> getUnresolvedFaults() {
        return dataStore.getSensorFaultEvents().stream().filter(f -> !f.isResolved()).toList();
    }

    public String generateHealthReport() {
        evaluateAllSensors();
        return formatSensorStatusList("Sensor Health Report (All Sensors)", new ArrayList<>(dataStore.getSensors().values()));
    }

    public String generateStatusFilteredReport(SensorStatus status) {
        evaluateAllSensors();
        List<Sensor> filtered = dataStore.getSensors().values().stream()
                .filter(s -> s.getStatus() == status)
                .toList();
        return formatSensorStatusList("Sensors with Status: " + status, filtered);
    }

    private String formatSensorStatusList(String title, List<Sensor> sensors) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== ").append(title).append(" ===\n");
        sb.append(String.format("Total: %d | Active: %d | Inactive: %d | Faulty: %d\n",
                dataStore.getSensors().size(),
                getActiveSensors().size(),
                getInactiveSensors().size(),
                getFaultySensors().size()));
        sb.append("-----------------------------------------------------------------------------------------------------\n");
        sb.append(String.format("%-10s %-10s %-24s %-10s %-8s %-20s %-10s\n",
                "SensorID", "CrateID", "Type", "Status", "InvCnt", "Last Heartbeat", "Timeout(s)"));
        sb.append("-----------------------------------------------------------------------------------------------------\n");
        if (sensors.isEmpty()) {
            sb.append("  No sensors matching criteria.\n");
            return sb.toString();
        }
        for (Sensor s : sensors) {
            sb.append(String.format("%-10s %-10s %-24s %-10s %-8d %-20s %-10d\n",
                    s.getSensorId(),
                    s.getCrateId() != null ? s.getCrateId() : "Unassigned",
                    s.getSensorType(),
                    s.getStatus(),
                    s.getConsecutiveInvalidReadings(),
                    s.getLastHeartbeatTime() != null ? s.getLastHeartbeatTime().withNano(0).toString() : "Never",
                    s.getTimeoutSeconds()));
        }
        return sb.toString();
    }

    public String generateSensorFaultHistoryReport() {
        evaluateAllSensors();
        StringBuilder sb = new StringBuilder();
        sb.append("=== Sensor Fault & Recovery History ===\n");
        List<SensorFaultEvent> events = dataStore.getSensorFaultEvents();
        sb.append(String.format("Total Fault Records: %d | Unresolved: %d\n",
                events.size(), events.stream().filter(f -> !f.isResolved()).count()));
        sb.append("---------------------------------------------------------------------------------------------------------------\n");
        if (events.isEmpty()) {
            sb.append("  No sensor fault events recorded.\n");
            return sb.toString();
        }
        for (SensorFaultEvent f : events) {
            sb.append("  ").append(f).append("\n");
        }
        return sb.toString();
    }

    public String generateAffectedCratesAndShipmentsReport() {
        evaluateAllSensors();
        StringBuilder sb = new StringBuilder();
        sb.append("=== Affected Crates & Shipments (Sensor Faults / Inspection Required) ===\n");
        sb.append("-----------------------------------------------------------------------------------------------------\n");

        List<Sensor> problemSensors = dataStore.getSensors().values().stream()
                .filter(s -> s.getStatus() != SensorStatus.ACTIVE)
                .toList();

        sb.append("1. Non-Active Sensors & Linked Crates/Shipments:\n");
        if (problemSensors.isEmpty()) {
            sb.append("   None. All sensors are currently ACTIVE.\n");
        } else {
            for (Sensor s : problemSensors) {
                Crate crate = resolveAssociatedCrate(s);
                Shipment shipment = resolveAffectedActiveShipment(crate);
                sb.append(String.format("   - Sensor %s [%s] -> Crate: %s | Active Shipment: %s | Trip: %s\n",
                        s.getSensorId(), s.getStatus(),
                        crate != null ? crate.getCrateId() : (s.getCrateId() != null ? s.getCrateId() : "None"),
                        shipment != null ? shipment.getShipmentId() + " (" + shipment.getStatus() + ")" : "None",
                        crate != null && crate.getCurrentTripId() != null ? crate.getCurrentTripId() : "None"));
            }
        }

        sb.append("\n2. Shipments Flagged for Inspection:\n");
        List<Shipment> flagged = dataStore.getShipments().values().stream()
                .filter(Shipment::isInspectionRequired)
                .toList();
        if (flagged.isEmpty()) {
            sb.append("   No shipments currently flagged for inspection.\n");
        } else {
            for (Shipment sh : flagged) {
                sb.append(String.format("   - Shipment %s [%s] -> Crates: %s | Reason: %s\n",
                        sh.getShipmentId(), sh.getStatus(), sh.getAllocatedCrateIds(),
                        sh.getInspectionReason() != null ? sh.getInspectionReason() : "Sensor monitoring alert"));
            }
        }
        return sb.toString();
    }

    private void recordSystemEvent(ShipmentEvent evt) {
        dataStore.addEvent(evt);
        if (eventPersistenceHook != null) {
            eventPersistenceHook.accept(evt);
        }
    }

    private void persistFault(SensorFaultEvent fault) {
        if (faultPersistenceHook != null) {
            faultPersistenceHook.accept(fault);
        }
    }

    private void persistShipment(Shipment shipment) {
        if (shipmentPersistenceHook != null) {
            shipmentPersistenceHook.accept(shipment);
        }
    }

    private void persistSensor(Sensor sensor) {
        if (sensorPersistenceHook != null) {
            sensorPersistenceHook.accept(sensor);
        }
    }
}
