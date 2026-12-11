package pharmatrack.logistics.model;

import pharmatrack.common.util.InputValidator;
import pharmatrack.json.JsonCreator;
import pharmatrack.json.JsonProperty;

import java.util.Objects;

/**
 * Represents the quantity allocated from a specific ProductBatch for a Shipment
 * under split-batch FEFO allocation.
 */
public class BatchAllocation {
    private final String batchId;
    private final String warehouseId;
    private final int quantity;

    @JsonCreator
    public BatchAllocation(
            @JsonProperty("batchId") String batchId,
            @JsonProperty("warehouseId") String warehouseId,
            @JsonProperty("quantity") int quantity) {
        this.batchId = InputValidator.requireNonEmpty(batchId, "Batch ID");
        this.warehouseId = InputValidator.requireNonEmpty(warehouseId, "Warehouse ID");
        this.quantity = InputValidator.requirePositive(quantity, "Allocated Quantity");
    }

    public String getBatchId() {
        return batchId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public int getQuantity() {
        return quantity;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BatchAllocation that)) return false;
        return quantity == that.quantity
                && Objects.equals(batchId, that.batchId)
                && Objects.equals(warehouseId, that.warehouseId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(batchId, warehouseId, quantity);
    }

    @Override
    public String toString() {
        return String.format("%s@%s (%d units)", batchId, warehouseId, quantity);
    }
}
