package pharmatrack.logistics.service;

import pharmatrack.logistics.model.BatchAllocation;
import pharmatrack.logistics.model.Vehicle;
import pharmatrack.logistics.model.Warehouse;
import pharmatrack.logistics.routing.CheckpointGenerator;
import pharmatrack.logistics.routing.GeocodingService;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.Crate;
import pharmatrack.temperature.model.PharmaceuticalProduct;
import pharmatrack.temperature.model.ProductBatch;
import pharmatrack.temperature.model.TemperaturePolicy;
import pharmatrack.temperature.service.CrateInventoryService;
import pharmatrack.temperature.service.ExpiryManagementService;
import pharmatrack.temperature.service.ProductBatchService;
import pharmatrack.temperature.service.ProductService;
import pharmatrack.temperature.service.TemperaturePolicyService;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;

public class WarehouseSelectionService {
    private final InMemoryDataStore dataStore;
    private final WarehouseService warehouseService;
    private final WarehouseInventoryService inventoryService;
    private final ProductService productService;
    private final ProductBatchService batchService;
    private final TemperaturePolicyService policyService;
    private final CrateInventoryService crateInventoryService;
    private final VehicleService vehicleService;
    private final VehicleCompatibilityValidator vehicleValidator;
    private final GeocodingService geocodingService;
    private final ExpiryManagementService expiryManagementService;

    public static class WarehouseFeasibilityResult {
        private final Warehouse selectedWarehouse;
        private final ProductBatch selectedBatch;
        private final List<BatchAllocation> batchAllocations;
        private final List<Crate> compatibleCrates;
        private final Vehicle availableVehicle;
        private final double distanceKm;
        private final boolean feasible;
        private final String explanation;
        private final List<String> evaluationLogs;

        public WarehouseFeasibilityResult(Warehouse selectedWarehouse, ProductBatch selectedBatch, List<Crate> compatibleCrates, Vehicle availableVehicle, boolean feasible, String explanation, List<String> evaluationLogs) {
            this(selectedWarehouse, selectedBatch, Collections.emptyList(), compatibleCrates, availableVehicle, 0.0, feasible, explanation, evaluationLogs);
        }

        public WarehouseFeasibilityResult(Warehouse selectedWarehouse, ProductBatch selectedBatch, List<BatchAllocation> batchAllocations, List<Crate> compatibleCrates, Vehicle availableVehicle, double distanceKm, boolean feasible, String explanation, List<String> evaluationLogs) {
            this.selectedWarehouse = selectedWarehouse;
            this.selectedBatch = selectedBatch;
            this.batchAllocations = batchAllocations != null ? Collections.unmodifiableList(new ArrayList<>(batchAllocations)) : Collections.emptyList();
            this.compatibleCrates = compatibleCrates != null ? compatibleCrates : Collections.emptyList();
            this.availableVehicle = availableVehicle;
            this.distanceKm = distanceKm;
            this.feasible = feasible;
            this.explanation = explanation;
            this.evaluationLogs = evaluationLogs != null ? evaluationLogs : Collections.emptyList();
        }

        public Warehouse getSelectedWarehouse() {
            return selectedWarehouse;
        }

        public ProductBatch getSelectedBatch() {
            return selectedBatch;
        }

        public List<BatchAllocation> getBatchAllocations() {
            return batchAllocations;
        }

        public List<Crate> getCompatibleCrates() {
            return compatibleCrates;
        }

        public Vehicle getAvailableVehicle() {
            return availableVehicle;
        }

        public double getDistanceKm() {
            return distanceKm;
        }

        public boolean isFeasible() {
            return feasible;
        }

        public String getExplanation() {
            return explanation;
        }

        public List<String> getEvaluationLogs() {
            return evaluationLogs;
        }
    }

    public WarehouseSelectionService(InMemoryDataStore dataStore, WarehouseService warehouseService, WarehouseInventoryService inventoryService, ProductService productService, ProductBatchService batchService, TemperaturePolicyService policyService, CrateInventoryService crateInventoryService, VehicleService vehicleService, VehicleCompatibilityValidator vehicleValidator, GeocodingService geocodingService) {
        this(dataStore, warehouseService, inventoryService, productService, batchService, policyService,
                crateInventoryService, vehicleService, vehicleValidator, geocodingService, new ExpiryManagementService(dataStore));
    }

    public WarehouseSelectionService(InMemoryDataStore dataStore, WarehouseService warehouseService, WarehouseInventoryService inventoryService, ProductService productService, ProductBatchService batchService, TemperaturePolicyService policyService, CrateInventoryService crateInventoryService, VehicleService vehicleService, VehicleCompatibilityValidator vehicleValidator, GeocodingService geocodingService, ExpiryManagementService expiryManagementService) {
        this.dataStore = dataStore;
        this.warehouseService = warehouseService;
        this.inventoryService = inventoryService;
        this.productService = productService;
        this.batchService = batchService;
        this.policyService = policyService;
        this.crateInventoryService = crateInventoryService;
        this.vehicleService = vehicleService;
        this.vehicleValidator = vehicleValidator;
        this.geocodingService = geocodingService;
        this.expiryManagementService = expiryManagementService != null ? expiryManagementService : new ExpiryManagementService(dataStore);
    }

    public WarehouseFeasibilityResult selectFeasibleWarehouse(String destinationCity, String productId, int requiredQuantity, int requiredCrates, LocalDateTime deliveryDeadline) {

        List<String> logs = new ArrayList<>();
        double[] destCoords = geocodingService.geocode(destinationCity);

        PharmaceuticalProduct product = productService.findProductById(productId)
                .orElseThrow(() -> new IllegalArgumentException("Product " + productId + " not found."));
        TemperaturePolicy policy = policyService.findPolicyById(product.getPolicyId())
                .orElseThrow(() -> new IllegalArgumentException("Policy " + product.getPolicyId() + " not found."));

        List<Warehouse> allWarehouses = warehouseService.getAllWarehouses();
        if (allWarehouses.isEmpty()) {
            logs.add("No warehouses registered in system.");
            return new WarehouseFeasibilityResult(null, null, null, null, false, "No warehouses available.", logs);
        }

        allWarehouses.sort(Comparator.comparingDouble(wh -> CheckpointGenerator.haversineDistanceKm(wh.getLatitude(), wh.getLongitude(), destCoords[0], destCoords[1])));

        logs.add(String.format("Evaluating %d warehouses (FEFO + logistics constraints) for order: Product %s, Qty: %d, Crates: %d -> %s",
                allWarehouses.size(), productId, requiredQuantity, requiredCrates, destinationCity));

        List<WarehouseFeasibilityResult> feasibleCandidates = new ArrayList<>();

        for (Warehouse wh : allWarehouses) {
            String whId = wh.getWarehouseId();
            double distKm = CheckpointGenerator.haversineDistanceKm(wh.getLatitude(), wh.getLongitude(), destCoords[0], destCoords[1]);
            logs.add(String.format("Evaluating %s (%s) - Air distance: %.1f km", whId, wh.getCity(), distKm));

            List<ProductBatch> eligibleFefoBatches = inventoryService.getEligibleBatchesFEFO(whId, productId);
            int totalEligibleQty = eligibleFefoBatches.stream().mapToInt(ProductBatch::getAvailableQuantity).sum();
            if (totalEligibleQty < requiredQuantity) {
                logs.add(String.format("  [Rejected] %s: Insufficient non-expired/unblocked stock of product %s (Required: %d, Eligible Available: %d)",
                        whId, productId, requiredQuantity, totalEligibleQty));
                continue;
            }

            List<BatchAllocation> fefoPlan = expiryManagementService.planFEFOAllocation(eligibleFefoBatches, requiredQuantity);
            ProductBatch primaryBatch = eligibleFefoBatches.get(0);

            List<Crate> compatibleCrates = crateInventoryService.findCompatibleAvailableCrates(whId, policy, requiredCrates);
            if (compatibleCrates.size() < requiredCrates) {
                logs.add(String.format("  [Rejected] %s: Insufficient compatible available crates for policy %s (Needed: %d, Found: %d)",
                        whId, policy.getPolicyId(), requiredCrates, compatibleCrates.size()));
                continue;
            }

            List<Vehicle> availableVehicles = vehicleService.getAvailableVehiclesByWarehouse(whId);
            if (availableVehicles.isEmpty()) {
                logs.add(String.format("  [Rejected] %s: No available vehicles currently stationed at warehouse.", whId));
                continue;
            }

            Vehicle chosenVehicle = null;
            String lastVehicleErr = null;
            for (Vehicle candidateVehicle : availableVehicles) {
                try {
                    vehicleValidator.validateVehicleForDispatch(candidateVehicle, whId, compatibleCrates);
                    chosenVehicle = candidateVehicle;
                    break;
                } catch (Exception ex) {
                    lastVehicleErr = ex.getMessage();
                }
            }
            if (chosenVehicle == null) {
                logs.add(String.format("  [Rejected] %s: No vehicle satisfied compatibility checks (%s)", whId, lastVehicleErr));
                continue;
            }

            if (deliveryDeadline != null) {
                double estTravelHours = (distKm * 1.25) / 60.0;
                long hoursToDeadline = ChronoUnit.HOURS.between(LocalDateTime.now(), deliveryDeadline);
                if (hoursToDeadline < 0 || estTravelHours > hoursToDeadline) {
                    logs.add(String.format("  [Rejected] %s: Travel duration (est. %.1f hrs) exceeds deadline window (%d hrs)",
                            whId, estTravelHours, hoursToDeadline));
                    continue;
                }
            }

            String planSummary = fefoPlan.stream()
                    .map(a -> a.getBatchId() + ":" + a.getQuantity())
                    .reduce((a, b) -> a + ", " + b)
                    .orElse("None");
            String candidateExplanation = String.format(
                    "Feasible warehouse %s (%s, %.1f km) | FEFO Plan: [%s] (Earliest Expiry: %s), %d crates, Vehicle %s.",
                    whId, wh.getCity(), distKm, planSummary, primaryBatch.getExpiryDate(), compatibleCrates.size(), chosenVehicle.getVehicleId());
            logs.add("  [FEASIBLE] " + candidateExplanation);

            feasibleCandidates.add(new WarehouseFeasibilityResult(
                    wh, primaryBatch, fefoPlan, compatibleCrates, chosenVehicle, distKm, true, candidateExplanation, logs));
        }

        if (feasibleCandidates.isEmpty()) {
            String failureMsg = "No feasible warehouse found satisfying stock, FEFO expiry, crate compatibility, vehicle availability, and deadline requirements.";
            logs.add("  [FAILED] " + failureMsg);
            return new WarehouseFeasibilityResult(null, null, Collections.emptyList(), null, null, 0.0, false, failureMsg, logs);
        }
        feasibleCandidates.sort(Comparator
                .comparing((WarehouseFeasibilityResult r) -> r.getSelectedBatch().getExpiryDate())
                .thenComparingDouble(WarehouseFeasibilityResult::getDistanceKm)
                .thenComparing(r -> r.getSelectedBatch().getMfgDate())
                .thenComparing(r -> r.getSelectedBatch().getBatchId()));

        WarehouseFeasibilityResult winner = feasibleCandidates.get(0);
        String planSummary = winner.getBatchAllocations().stream()
                .map(a -> a.getBatchId() + " (" + a.getQuantity() + " units)")
                .reduce((a, b) -> a + " + " + b)
                .orElse("None");
        String finalExplanation = String.format(
                "Selected %s (%s, %.1f km) via FEFO: [%s] (Earliest Expiry: %s), %d compatible crates, Vehicle %s.",
                winner.getSelectedWarehouse().getWarehouseId(), winner.getSelectedWarehouse().getCity(),
                winner.getDistanceKm(), planSummary, winner.getSelectedBatch().getExpiryDate(),
                winner.getCompatibleCrates().size(), winner.getAvailableVehicle().getVehicleId());
        logs.add("  [SUCCESS] " + finalExplanation);

        return new WarehouseFeasibilityResult(
                winner.getSelectedWarehouse(),
                winner.getSelectedBatch(),
                winner.getBatchAllocations(),
                winner.getCompatibleCrates(),
                winner.getAvailableVehicle(),
                winner.getDistanceKm(),
                true,
                finalExplanation,
                logs);
    }
}
