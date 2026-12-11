package pharmatrack.temperature.service;

import pharmatrack.common.exception.ResourceUnavailableException;
import pharmatrack.common.exception.ValidationException;
import pharmatrack.common.util.IdGenerator;
import pharmatrack.common.util.InputValidator;
import pharmatrack.logistics.model.BatchAllocation;
import pharmatrack.logistics.model.ShipmentEvent;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.ExpiryStatus;
import pharmatrack.temperature.model.ProductBatch;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
public class ExpiryManagementService {
    public static final int DEFAULT_WARNING_DAYS = 30;

    public static final Comparator<ProductBatch> FEFO_COMPARATOR = Comparator
            .comparing(ProductBatch::getExpiryDate)
            .thenComparing(ProductBatch::getMfgDate)
            .thenComparing(ProductBatch::getBatchId);

    private final InMemoryDataStore dataStore;
    private int warningPeriodDays;
    private final Map<String, String> alertedTierByBatch = new ConcurrentHashMap<>();
    private Consumer<ShipmentEvent> eventPersistenceHook;

    public ExpiryManagementService(InMemoryDataStore dataStore) {
        this(dataStore, DEFAULT_WARNING_DAYS);
    }

    public ExpiryManagementService(InMemoryDataStore dataStore, int warningPeriodDays) {
        this.dataStore = dataStore;
        this.warningPeriodDays = warningPeriodDays > 0 ? warningPeriodDays : DEFAULT_WARNING_DAYS;
    }

    public int getWarningPeriodDays() {
        return warningPeriodDays;
    }

    public void setWarningPeriodDays(int warningPeriodDays) {
        InputValidator.requirePositive(warningPeriodDays, "Warning Period Days");
        this.warningPeriodDays = warningPeriodDays;
    }

    public void setEventPersistenceHook(Consumer<ShipmentEvent> eventPersistenceHook) {
        this.eventPersistenceHook = eventPersistenceHook;
    }
    public void syncAlertHistoryFromEvents() {
        alertedTierByBatch.clear();
        for (ShipmentEvent evt : dataStore.getEvents()) {
            if (evt == null) continue;
            if ("BatchExpiryAlertEvent".equals(evt.getEventType()) && evt.getDescription() != null) {
                String desc = evt.getDescription();
                for (ProductBatch batch : dataStore.getBatches().values()) {
                    if (desc.contains("Batch " + batch.getBatchId() + " ")) {
                        if (desc.contains("[EXPIRED]")) {
                            alertedTierByBatch.put(batch.getBatchId(), "EXPIRED");
                        } else if (desc.contains("[7_DAYS]")) {
                            alertedTierByBatch.put(batch.getBatchId(), "7_DAYS");
                        } else if (desc.contains("[15_DAYS]")) {
                            alertedTierByBatch.put(batch.getBatchId(), "15_DAYS");
                        } else if (desc.contains("[30_DAYS]")) {
                            alertedTierByBatch.put(batch.getBatchId(), "30_DAYS");
                        }
                    }
                }
            }
        }
    }

    public long getDaysRemaining(ProductBatch batch) {
        return getDaysRemaining(batch, LocalDate.now());
    }

    public long getDaysRemaining(ProductBatch batch, LocalDate referenceDate) {
        if (batch == null) {
            throw new ValidationException("Batch cannot be null.");
        }
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        return ChronoUnit.DAYS.between(ref, batch.getExpiryDate());
    }

    public boolean isExpired(ProductBatch batch) {
        return isExpired(batch, LocalDate.now());
    }

    public boolean isExpired(ProductBatch batch, LocalDate referenceDate) {
        if (batch == null) return true;
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        return ref.isAfter(batch.getExpiryDate());
    }

    public ExpiryStatus classifyBatch(ProductBatch batch) {
        return classifyBatch(batch, LocalDate.now());
    }

    public ExpiryStatus classifyBatch(ProductBatch batch, LocalDate referenceDate) {
        if (batch == null) {
            throw new ValidationException("Batch cannot be null.");
        }
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();

        if (batch.isBlocked()) {
            return ExpiryStatus.BLOCKED;
        }
        if (ref.isAfter(batch.getExpiryDate())) {
            return ExpiryStatus.EXPIRED;
        }
        long daysRemaining = getDaysRemaining(batch, ref);
        if (daysRemaining <= warningPeriodDays) {
            return ExpiryStatus.EXPIRING_SOON;
        }
        return ExpiryStatus.VALID;
    }

    public boolean isBatchEligibleForFEFO(ProductBatch batch, String productId) {
        return isBatchEligibleForFEFO(batch, productId, LocalDate.now());
    }

    public boolean isBatchEligibleForFEFO(ProductBatch batch, String productId, LocalDate referenceDate) {
        if (batch == null || productId == null) {
            return false;
        }
        return batch.getProductId().equals(productId)
                && !batch.isBlocked()
                && !isExpired(batch, referenceDate)
                && batch.getAvailableQuantity() > 0;
    }

    public List<ProductBatch> getEligibleBatchesInFEFOOrder(Collection<ProductBatch> candidates, String productId) {
        return getEligibleBatchesInFEFOOrder(candidates, productId, LocalDate.now());
    }

    public List<ProductBatch> getEligibleBatchesInFEFOOrder(Collection<ProductBatch> candidates, String productId, LocalDate referenceDate) {
        if (candidates == null || candidates.isEmpty()) {
            return Collections.emptyList();
        }
        return candidates.stream()
                .filter(b -> isBatchEligibleForFEFO(b, productId, referenceDate))
                .sorted(FEFO_COMPARATOR)
                .toList();
    }
    public List<BatchAllocation> planFEFOAllocation(List<ProductBatch> sortedEligibleBatches, int requiredQuantity) {
        InputValidator.requirePositive(requiredQuantity, "Required Quantity");
        if (sortedEligibleBatches == null || sortedEligibleBatches.isEmpty()) {
            throw new ResourceUnavailableException("No eligible non-expired, unblocked batches available for allocation.");
        }

        List<BatchAllocation> plan = new ArrayList<>();
        int remaining = requiredQuantity;

        for (ProductBatch batch : sortedEligibleBatches) {
            if (remaining == 0) {
                break;
            }
            if (batch.isBlocked() || isExpired(batch)) {
                continue;
            }
            int available = batch.getAvailableQuantity();
            if (available <= 0) {
                continue;
            }
            int quantityToTake = Math.min(available, remaining);
            plan.add(new BatchAllocation(batch.getBatchId(), batch.getWarehouseId(), quantityToTake));
            remaining -= quantityToTake;
        }

        if (remaining > 0) {
            int totalAvailable = sortedEligibleBatches.stream()
                    .filter(b -> !b.isBlocked() && !isExpired(b))
                    .mapToInt(ProductBatch::getAvailableQuantity)
                    .sum();
            throw new ResourceUnavailableException(String.format(
                    "Insufficient eligible FEFO stock: required %d units, total available across eligible batches is %d units.",
                    requiredQuantity, totalAvailable));
        }

        return plan;
    }

    public List<ProductBatch> getExpiredBatches() {
        return getExpiredBatches(LocalDate.now());
    }

    public List<ProductBatch> getExpiredBatches(LocalDate referenceDate) {
        return dataStore.getBatches().values().stream()
                .filter(b -> isExpired(b, referenceDate))
                .sorted(FEFO_COMPARATOR)
                .toList();
    }

    public List<ProductBatch> getBlockedBatches() {
        return dataStore.getBatches().values().stream()
                .filter(ProductBatch::isBlocked)
                .sorted(FEFO_COMPARATOR)
                .toList();
    }

    public List<ProductBatch> getBatchesExpiringWithinDays(int days) {
        return getBatchesExpiringWithinDays(days, LocalDate.now());
    }

    public List<ProductBatch> getBatchesExpiringWithinDays(int days, LocalDate referenceDate) {
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        return dataStore.getBatches().values().stream()
                .filter(b -> !b.isBlocked() && !isExpired(b, ref))
                .filter(b -> getDaysRemaining(b, ref) <= days)
                .sorted(FEFO_COMPARATOR)
                .toList();
    }

    public List<ProductBatch> getValidBatches() {
        return getValidBatches(LocalDate.now());
    }

    public List<ProductBatch> getValidBatches(LocalDate referenceDate) {
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        return dataStore.getBatches().values().stream()
                .filter(b -> classifyBatch(b, ref) == ExpiryStatus.VALID)
                .sorted(FEFO_COMPARATOR)
                .toList();
    }

    public List<ProductBatch> getAllAllocatableBatches() {
        return getAllAllocatableBatches(LocalDate.now());
    }

    public List<ProductBatch> getAllAllocatableBatches(LocalDate referenceDate) {
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        return dataStore.getBatches().values().stream()
                .filter(b -> !b.isBlocked() && !isExpired(b, ref) && b.getAvailableQuantity() > 0)
                .sorted(FEFO_COMPARATOR)
                .toList();
    }
    public List<ShipmentEvent> generateExpiryAlerts() {
        return generateExpiryAlerts(LocalDate.now());
    }

    public List<ShipmentEvent> generateExpiryAlerts(LocalDate referenceDate) {
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();
        List<ShipmentEvent> newlyGenerated = new ArrayList<>();

        for (ProductBatch batch : dataStore.getBatches().values()) {
            if (batch.isBlocked()) {
                continue;
            }
            long daysRemaining = getDaysRemaining(batch, ref);
            String tier = resolveAlertTier(daysRemaining);
            if (tier == null) {
                alertedTierByBatch.remove(batch.getBatchId());
                continue;
            }

            String previousTier = alertedTierByBatch.get(batch.getBatchId());
            if (tier.equals(previousTier)) {
                continue;
            }

            alertedTierByBatch.put(batch.getBatchId(), tier);
            String desc = buildAlertDescription(batch, daysRemaining, tier);
            ShipmentEvent event = new ShipmentEvent(
                    IdGenerator.nextId("EVT"),
                    "BatchExpiryAlertEvent",
                    null,
                    null,
                    null,
                    desc
            );
            dataStore.addEvent(event);
            if (eventPersistenceHook != null) {
                eventPersistenceHook.accept(event);
            }
            newlyGenerated.add(event);
        }
        return newlyGenerated;
    }

    private String resolveAlertTier(long daysRemaining) {
        if (daysRemaining < 0) return "EXPIRED";
        if (daysRemaining <= 7) return "7_DAYS";
        if (daysRemaining <= 15) return "15_DAYS";
        if (daysRemaining <= warningPeriodDays) return "30_DAYS";
        return null;
    }

    private String buildAlertDescription(ProductBatch batch, long daysRemaining, String tier) {
        if ("EXPIRED".equals(tier)) {
            return String.format("[%s] Batch %s (Product %s, WH %s) has EXPIRED on %s (%d days past expiry). Stock (%d avail) excluded from dispatch.",
                    tier, batch.getBatchId(), batch.getProductId(), batch.getWarehouseId(),
                    batch.getExpiryDate(), Math.abs(daysRemaining), batch.getAvailableQuantity());
        }
        String todayNote = daysRemaining == 0 ? " (EXPIRES TODAY)" : "";
        return String.format("[%s] Batch %s (Product %s, WH %s) expires on %s (%d days remaining%s). Available: %d units.",
                tier, batch.getBatchId(), batch.getProductId(), batch.getWarehouseId(),
                batch.getExpiryDate(), daysRemaining, todayNote, batch.getAvailableQuantity());
    }

    public String generateExpiryReport(String title, List<ProductBatch> batches) {
        return generateExpiryReport(title, batches, LocalDate.now());
    }

    public String generateExpiryReport(String title, List<ProductBatch> batches, LocalDate referenceDate) {
        generateExpiryAlerts(referenceDate);
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now();

        StringBuilder sb = new StringBuilder();
        sb.append("=== ").append(title).append(" ===\n");
        sb.append(String.format("Reference Date: %s | Warning Period: %d days | Matching Batches: %d\n",
                ref, warningPeriodDays, batches.size()));
        sb.append("--------------------------------------------------------------------------------------------------------\n");
        sb.append(String.format("%-10s %-10s %-8s %-12s %-12s %-10s %-10s %-15s\n",
                "BatchID", "ProductID", "WH", "MfgDate", "ExpiryDate", "AvailQty", "DaysRem", "ExpiryStatus"));
        sb.append("--------------------------------------------------------------------------------------------------------\n");

        if (batches.isEmpty()) {
            sb.append("  No batches in this category.\n");
            return sb.toString();
        }

        for (ProductBatch b : batches) {
            ExpiryStatus status = classifyBatch(b, ref);
            long daysRem = getDaysRemaining(b, ref);
            String availDisplay = (status == ExpiryStatus.EXPIRED || status == ExpiryStatus.BLOCKED)
                    ? "0 (Held:" + b.getAvailableQuantity() + ")"
                    : String.valueOf(b.getAvailableQuantity());
            String daysStr = daysRem < 0 ? (daysRem + "d (Past)") : (daysRem == 0 ? "0d (Today)" : daysRem + "d");

            sb.append(String.format("%-10s %-10s %-8s %-12s %-12s %-10s %-10s %-15s\n",
                    b.getBatchId(), b.getProductId(), b.getWarehouseId(),
                    b.getMfgDate(), b.getExpiryDate(), availDisplay, daysStr, status));
        }
        return sb.toString();
    }

    public String generateFullExpirySummaryReport() {
        LocalDate ref = LocalDate.now();
        generateExpiryAlerts(ref);

        List<ProductBatch> all = dataStore.getBatches().values().stream().sorted(FEFO_COMPARATOR).toList();
        long expiredCount = all.stream().filter(b -> classifyBatch(b, ref) == ExpiryStatus.EXPIRED).count();
        long exp7Count = getBatchesExpiringWithinDays(7, ref).size();
        long exp15Count = getBatchesExpiringWithinDays(15, ref).size();
        long exp30Count = getBatchesExpiringWithinDays(warningPeriodDays, ref).size();
        long validCount = all.stream().filter(b -> classifyBatch(b, ref) == ExpiryStatus.VALID).count();
        long blockedCount = all.stream().filter(b -> classifyBatch(b, ref) == ExpiryStatus.BLOCKED).count();

        StringBuilder sb = new StringBuilder();
        sb.append("=== Expiry Management Overview ===\n");
        sb.append(String.format("Total Batches: %d | Valid (>%dd): %d | Expiring <=%dd: %d (<=15d: %d, <=7d: %d) | Expired: %d | Blocked: %d\n\n",
                all.size(), warningPeriodDays, validCount, warningPeriodDays, exp30Count, exp15Count, exp7Count, expiredCount, blockedCount));
        sb.append(generateExpiryReport("All Batches Expiry Status", all, ref));
        return sb.toString();
    }
}
