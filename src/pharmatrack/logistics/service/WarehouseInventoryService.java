package pharmatrack.logistics.service;

import pharmatrack.common.exception.ValidationException;
import pharmatrack.logistics.model.VehicleStatus;
import pharmatrack.logistics.model.WarehouseInventory;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.CrateStatus;
import pharmatrack.temperature.model.ExpiryStatus;
import pharmatrack.temperature.model.ProductBatch;
import pharmatrack.temperature.service.ExpiryManagementService;

import java.time.LocalDate;
import java.util.*;

public class WarehouseInventoryService {
    private final InMemoryDataStore dataStore;
    private final ExpiryManagementService expiryManagementService;

    public WarehouseInventoryService(InMemoryDataStore dataStore) {
        this(dataStore, new ExpiryManagementService(dataStore));
    }

    public WarehouseInventoryService(InMemoryDataStore dataStore, ExpiryManagementService expiryManagementService) {
        this.dataStore = dataStore;
        this.expiryManagementService = expiryManagementService != null
                ? expiryManagementService
                : new ExpiryManagementService(dataStore);
    }

    public WarehouseInventory getInventory(String warehouseId) {
        if (!dataStore.getWarehouses().containsKey(warehouseId)) {
            throw new ValidationException("Warehouse " + warehouseId + " does not exist.");
        }
        return dataStore.getWarehouseInventories().computeIfAbsent(warehouseId, WarehouseInventory::new);
    }

    public List<ProductBatch> getAvailableBatches(String warehouseId, String productId, int requiredQty) {
        WarehouseInventory inv = getInventory(warehouseId);
        return inv.getBatchIds().stream()
                .map(id -> dataStore.getBatches().get(id))
                .filter(b -> b != null
                        && expiryManagementService.isBatchEligibleForFEFO(b, productId)
                        && b.getAvailableQuantity() >= requiredQty)
                .sorted(ExpiryManagementService.FEFO_COMPARATOR)
                .toList();
    }
    public List<ProductBatch> getEligibleBatchesFEFO(String warehouseId, String productId) {
        WarehouseInventory inv = getInventory(warehouseId);
        List<ProductBatch> warehouseBatches = inv.getBatchIds().stream()
                .map(id -> dataStore.getBatches().get(id))
                .filter(Objects::nonNull)
                .toList();
        return expiryManagementService.getEligibleBatchesInFEFOOrder(warehouseBatches, productId);
    }

    public int getTotalAvailableQuantity(String warehouseId, String productId) {
        WarehouseInventory inv = getInventory(warehouseId);
        return inv.getBatchIds().stream()
                .map(id -> dataStore.getBatches().get(id))
                .filter(b -> expiryManagementService.isBatchEligibleForFEFO(b, productId))
                .mapToInt(ProductBatch::getAvailableQuantity)
                .sum();
    }

    public int getAvailableCrateCount(String warehouseId) {
        WarehouseInventory inv = getInventory(warehouseId);
        return (int) inv.getCrateIds().stream().map(id -> dataStore.getCrates().get(id)).filter(c -> c != null &&
                c.getStatus() == CrateStatus.AVAILABLE).count();
    }

    public int getAvailableVehicleCount(String warehouseId) {
        WarehouseInventory inv = getInventory(warehouseId);
        return (int) inv.getVehicleIds().stream().map(id -> dataStore.getVehicles().get(id)).filter(v -> v != null &&
                v.getStatus() == VehicleStatus.AVAILABLE).count();
    }

    public String generateInventoryReport(String warehouseId) {
        var wh = dataStore.getWarehouses().get(warehouseId);
        if (wh == null) return "Warehouse " + warehouseId + " not found.";

        WarehouseInventory inv = getInventory(warehouseId);
        LocalDate today = LocalDate.now();
        List<ProductBatch> batches = inv.getBatchIds().stream()
                .map(id -> dataStore.getBatches().get(id))
                .filter(Objects::nonNull)
                .sorted(ExpiryManagementService.FEFO_COMPARATOR)
                .toList();

        int validCount = 0;
        int expiringSoonCount = 0;
        int expiredCount = 0;
        int blockedCount = 0;
        int totalAvailableStock = 0;
        int totalReservedStock = 0;

        for (ProductBatch b : batches) {
            ExpiryStatus status = expiryManagementService.classifyBatch(b, today);
            switch (status) {
                case VALID -> {
                    validCount++;
                    totalAvailableStock += b.getAvailableQuantity();
                }
                case EXPIRING_SOON -> {
                    expiringSoonCount++;
                    totalAvailableStock += b.getAvailableQuantity();
                }
                case EXPIRED -> expiredCount++;
                case BLOCKED -> blockedCount++;
            }
            totalReservedStock += b.getReservedQuantity();
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("=== Inventory Report for %s (%s, %s) ===\n", wh.getWarehouseId(), wh.getName(), wh.getCity()));
        sb.append(String.format("Available Vehicles: %d / %d\n",
                getAvailableVehicleCount(warehouseId), inv.getVehicleIds().size()));
        sb.append(String.format("Available Crates: %d / %d\n",
                getAvailableCrateCount(warehouseId), inv.getCrateIds().size()));
        sb.append(String.format("Active Trips: %d | Pending Shipments: %d\n",
                inv.getActiveTripIds().size(), inv.getPendingShipmentIds().size()));
        sb.append(String.format("Batch Summary -> Total: %d | Valid: %d | Expiring Soon: %d | Expired: %d | Blocked: %d\n",
                batches.size(), validCount, expiringSoonCount, expiredCount, blockedCount));
        sb.append(String.format("Stock Summary -> Total Available (Eligible): %d | Reserved: %d\n",
                totalAvailableStock, totalReservedStock));
        sb.append("--- Batches Stored (FEFO Order) ---\n");
        sb.append(String.format("%-10s %-10s %-14s %-10s %-10s %-12s %-9s %-15s\n",
                "BatchID", "ProductID", "Available", "Reserved", "Total", "ExpiryDate", "DaysRem", "ExpiryStatus"));
        for (ProductBatch b : batches) {
            ExpiryStatus status = expiryManagementService.classifyBatch(b, today);
            long daysRem = expiryManagementService.getDaysRemaining(b, today);
            String availStr = (status == ExpiryStatus.EXPIRED || status == ExpiryStatus.BLOCKED)
                    ? "0 (Held:" + b.getAvailableQuantity() + ")"
                    : String.valueOf(b.getAvailableQuantity());
            String daysStr = daysRem < 0 ? (daysRem + "d") : (daysRem == 0 ? "0d(Today)" : daysRem + "d");

            sb.append(String.format("%-10s %-10s %-14s %-10d %-10d %-12s %-9s %-15s\n",
                    b.getBatchId(), b.getProductId(), availStr,
                    b.getReservedQuantity(), b.getTotalQuantity(), b.getExpiryDate(), daysStr, status));
        }
        return sb.toString();
    }
}
