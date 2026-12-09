package pharmatrack.temperature.model;

import pharmatrack.common.util.InputValidator;
import pharmatrack.json.JsonCreator;
import pharmatrack.json.JsonProperty;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * Tracks a sensor fault (communication loss, repeated invalid outputs, or hardware fault),
 * its linked crate/shipment/trip, and its acknowledgement & resolution lifecycle.
 */
public class SensorFaultEvent {
    private final String faultId;
    private final String sensorId;
    private final String crateId;
    private final String shipmentId;
    private final String tripId;
    private final SensorFaultCategory faultCategory;
    private final String description;
    private final LocalDateTime detectedAt;
    private boolean acknowledged;
    private String acknowledgedBy;
    private LocalDateTime acknowledgedAt;
    private boolean resolved;
    private LocalDateTime resolvedAt;
    private String resolutionNote;

    @JsonCreator
    public SensorFaultEvent(
            @JsonProperty("faultId") String faultId,
            @JsonProperty("sensorId") String sensorId,
            @JsonProperty("crateId") String crateId,
            @JsonProperty("shipmentId") String shipmentId,
            @JsonProperty("tripId") String tripId,
            @JsonProperty("faultCategory") SensorFaultCategory faultCategory,
            @JsonProperty("description") String description,
            @JsonProperty("detectedAt") LocalDateTime detectedAt,
            @JsonProperty("acknowledged") boolean acknowledged,
            @JsonProperty("acknowledgedBy") String acknowledgedBy,
            @JsonProperty("acknowledgedAt") LocalDateTime acknowledgedAt,
            @JsonProperty("resolved") boolean resolved,
            @JsonProperty("resolvedAt") LocalDateTime resolvedAt,
            @JsonProperty("resolutionNote") String resolutionNote) {
        this.faultId = InputValidator.requireNonEmpty(faultId, "Fault ID");
        this.sensorId = InputValidator.requireNonEmpty(sensorId, "Sensor ID");
        this.crateId = crateId;
        this.shipmentId = shipmentId;
        this.tripId = tripId;
        this.faultCategory = faultCategory != null ? faultCategory : SensorFaultCategory.HARDWARE_FAULT;
        this.description = description != null ? description : "";
        this.detectedAt = detectedAt != null ? detectedAt : LocalDateTime.now();
        this.acknowledged = acknowledged;
        this.acknowledgedBy = acknowledgedBy;
        this.acknowledgedAt = acknowledgedAt;
        this.resolved = resolved;
        this.resolvedAt = resolvedAt;
        this.resolutionNote = resolutionNote;
    }

    public SensorFaultEvent(String faultId, String sensorId, String crateId, String shipmentId,
                            String tripId, SensorFaultCategory faultCategory, String description) {
        this(faultId, sensorId, crateId, shipmentId, tripId, faultCategory, description,
                LocalDateTime.now(), false, null, null, false, null, null);
    }

    public String getFaultId() {
        return faultId;
    }

    public String getSensorId() {
        return sensorId;
    }

    public String getCrateId() {
        return crateId;
    }

    public String getShipmentId() {
        return shipmentId;
    }

    public String getTripId() {
        return tripId;
    }

    public SensorFaultCategory getFaultCategory() {
        return faultCategory;
    }

    public String getDescription() {
        return description;
    }

    public LocalDateTime getDetectedAt() {
        return detectedAt;
    }

    public boolean isAcknowledged() {
        return acknowledged;
    }

    public void setAcknowledged(boolean acknowledged) {
        this.acknowledged = acknowledged;
    }

    public String getAcknowledgedBy() {
        return acknowledgedBy;
    }

    public void setAcknowledgedBy(String acknowledgedBy) {
        this.acknowledgedBy = acknowledgedBy;
    }

    public LocalDateTime getAcknowledgedAt() {
        return acknowledgedAt;
    }

    public void setAcknowledgedAt(LocalDateTime acknowledgedAt) {
        this.acknowledgedAt = acknowledgedAt;
    }

    public boolean isResolved() {
        return resolved;
    }

    public void setResolved(boolean resolved) {
        this.resolved = resolved;
    }

    public LocalDateTime getResolvedAt() {
        return resolvedAt;
    }

    public void setResolvedAt(LocalDateTime resolvedAt) {
        this.resolvedAt = resolvedAt;
    }

    public String getResolutionNote() {
        return resolutionNote;
    }

    public void setResolutionNote(String resolutionNote) {
        this.resolutionNote = resolutionNote;
    }

    public void acknowledge(String operatorName) {
        this.acknowledged = true;
        this.acknowledgedBy = (operatorName == null || operatorName.trim().isEmpty()) ? "Operator" : operatorName.trim();
        this.acknowledgedAt = LocalDateTime.now();
    }

    public void resolve(String note) {
        this.resolved = true;
        this.resolvedAt = LocalDateTime.now();
        this.resolutionNote = note;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SensorFaultEvent that)) return false;
        return Objects.equals(faultId, that.faultId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(faultId);
    }

    @Override
    public String toString() {
        return String.format("[%s] %s | Sensor: %s | Crate: %s | Shipment: %s | Category: %s | Ack: %s | Resolved: %s | %s",
                detectedAt, faultId, sensorId,
                crateId != null ? crateId : "N/A",
                shipmentId != null ? shipmentId : "N/A",
                faultCategory, acknowledged, resolved, description);
    }
}
