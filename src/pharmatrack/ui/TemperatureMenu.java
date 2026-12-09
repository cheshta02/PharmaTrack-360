package pharmatrack.ui;

import pharmatrack.common.util.InputValidator;
import pharmatrack.db.DatabaseStorageService;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.model.*;
import pharmatrack.temperature.service.*;
import pharmatrack.temperature.simulator.SensorSimulator;

import java.time.LocalDate;
import java.util.*;

public class TemperatureMenu {
    private final InMemoryDataStore dataStore;
    private final ProductService productService;
    private final TemperaturePolicyService policyService;
    private final ProductBatchService batchService;
    private final CrateService crateService;
    private final SensorService sensorService;
    private final SensorSimulator sensorSimulator;
    private final TemperatureStatistics stats;
    private final ExpiryManagementService expiryService;
    private final SensorHealthMonitor sensorHealthMonitor;
    private final DatabaseStorageService dbStorage;

    public TemperatureMenu(InMemoryDataStore dataStore,
                           ProductService productService,
                           TemperaturePolicyService policyService,
                           ProductBatchService batchService,
                           CrateService crateService,
                           SensorService sensorService,
                           SensorSimulator sensorSimulator,
                           TemperatureStatistics stats) {
        this(dataStore, productService, policyService, batchService, crateService, sensorService,
                sensorSimulator, stats, new ExpiryManagementService(dataStore),
                new SensorHealthMonitor(dataStore), null);
    }

    public TemperatureMenu(InMemoryDataStore dataStore,
                           ProductService productService,
                           TemperaturePolicyService policyService,
                           ProductBatchService batchService,
                           CrateService crateService,
                           SensorService sensorService,
                           SensorSimulator sensorSimulator,
                           TemperatureStatistics stats,
                           ExpiryManagementService expiryService,
                           SensorHealthMonitor sensorHealthMonitor,
                           DatabaseStorageService dbStorage) {
        this.dataStore = dataStore;
        this.productService = productService;
        this.policyService = policyService;
        this.batchService = batchService;
        this.crateService = crateService;
        this.sensorService = sensorService;
        this.sensorSimulator = sensorSimulator;
        this.stats = stats;
        this.expiryService = expiryService != null ? expiryService : new ExpiryManagementService(dataStore);
        this.sensorHealthMonitor = sensorHealthMonitor != null ? sensorHealthMonitor : new SensorHealthMonitor(dataStore);
        this.dbStorage = dbStorage;
    }

    public void display(Scanner scanner) {
        while (true) {
            System.out.println("\n========================================================");
            System.out.println("       MODULE 1: TEMPERATURE INTELLIGENCE MENU          ");
            System.out.println("========================================================");
            System.out.println(" 1. Register Pharmaceutical Product");
            System.out.println(" 2. View All Products");
            System.out.println(" 3. Register Temperature Policy");
            System.out.println(" 4. View Temperature Policies");
            System.out.println(" 5. Register Product Batch");
            System.out.println(" 6. View Product Batches (with Expiry Status)");
            System.out.println(" 7. View All Crates and Validated Capabilities");
            System.out.println(" 8. Toggle Sensor Simulation (" + (sensorSimulator.isRunning() ? "RUNNING" : "STOPPED") + ")");
            System.out.println(" 9. Inject Temperature Spike / Drop (Excursion Test)");
            System.out.println(" 10. Sensor Health, Fault Simulation & Recovery");
            System.out.println(" 11. Block / Unblock Product Batch");
            System.out.println(" 12. Expiry Management & Alerts");
            System.out.println(" 0. Back to Main Menu");
            System.out.println("========================================================");

            int choice = InputValidator.readInt(scanner, "Select option", 0, 12);
            switch (choice) {
                case 1 -> handleRegisterProduct(scanner);
                case 2 -> handleViewProducts();
                case 3 -> handleRegisterPolicy(scanner);
                case 4 -> handleViewPolicies();
                case 5 -> handleRegisterBatch(scanner);
                case 6 -> handleViewBatches();
                case 7 -> handleViewCrates();
                case 8 -> handleToggleSimulation();
                case 9 -> handleInjectExcursion(scanner);
                case 10 -> handleSensorManagementMenu(scanner);
                case 11 -> handleToggleBatchBlock(scanner);
                case 12 -> handleExpiryMenu(scanner);
                case 0 -> { return; }
            }
        }
    }

    private void handleRegisterProduct(Scanner scanner) {
        try {
            System.out.println("\n--- Register Pharmaceutical Product ---");
            String pId = InputValidator.readString(scanner, "Product ID (leave empty for auto-generated)", true);
            String name = InputValidator.readString(scanner, "Product Name", false);
            String category = InputValidator.readString(scanner, "Category (e.g. Vaccine, Biologics, Pharmaceutical)", false);
            String desc = InputValidator.readString(scanner, "Description", true);
            String polId = InputValidator.readString(scanner, "Applicable Policy ID (e.g. POL001)", false);

            var product = productService.registerProduct(pId.isEmpty() ? null : pId, name, category, desc, polId);
            if (dbStorage != null) dbStorage.saveProduct(product);
            System.out.println("  [+] Success: Product registered -> " + product);
        } catch (Exception e) {
            System.out.println("  [!] Error: " + e.getMessage());
        }
    }

    private void handleViewProducts() {
        System.out.println("\n--- Registered Pharmaceutical Products ---");
        List<PharmaceuticalProduct> list = productService.getAllProducts();
        if (list.isEmpty()) {
            System.out.println("No products registered.");
            return;
        }
        System.out.printf("%-10s %-32s %-15s %-10s %-8s\n", "ID", "Name", "Category", "PolicyID", "Active");
        System.out.println("-----------------------------------------------------------------------------");
        for (PharmaceuticalProduct p : list) {
            System.out.printf("%-10s %-32s %-15s %-10s %-8s\n",
                    p.getProductId(), p.getName(), p.getCategory(), p.getPolicyId(), p.isActive());
        }
    }

    private void handleRegisterPolicy(Scanner scanner) {
        try {
            System.out.println("\n--- Register Temperature Policy ---");
            String polId = InputValidator.readString(scanner, "Policy ID (leave empty for auto-generated)", true);
            String name = InputValidator.readString(scanner, "Policy Name", false);
            double minTemp = InputValidator.readDouble(scanner, "Minimum Permitted Temperature (°C)");
            double maxTemp = InputValidator.readDouble(scanner, "Maximum Permitted Temperature (°C)");
            String desc = InputValidator.readString(scanner, "Reference / Description", true);

            var policy = policyService.registerPolicy(polId.isEmpty() ? null : polId, name, minTemp, maxTemp, "°C", "1.0", desc);
            if (dbStorage != null) dbStorage.savePolicy(policy);
            System.out.println("  [+] Success: Policy registered -> " + policy);
        } catch (Exception e) {
            System.out.println("  [!] Error: " + e.getMessage());
        }
    }

    private void handleViewPolicies() {
        System.out.println("\n--- Temperature Policies ---");
        List<TemperaturePolicy> list = policyService.getAllPolicies();
        if (list.isEmpty()) {
            System.out.println("No policies registered.");
            return;
        }
        System.out.printf("%-10s %-30s %-20s %-8s %-8s\n", "ID", "Name", "Permitted Range", "Version", "Active");
        System.out.println("--------------------------------------------------------------------------------");
        for (TemperaturePolicy p : list) {
            String range = String.format("%.1f%s to %.1f%s", p.getMinTemp(), p.getUnit(), p.getMaxTemp(), p.getUnit());
            System.out.printf("%-10s %-30s %-20s %-8s %-8s\n", p.getPolicyId(), p.getName(), range, p.getVersion(), p.isActive());
        }
    }

    private void handleRegisterBatch(Scanner scanner) {
        try {
            System.out.println("\n--- Register Product Batch ---");
            String bId = InputValidator.readString(scanner, "Batch ID (leave empty for auto-generated)", true);
            String prodId = InputValidator.readString(scanner, "Product ID", false);
            int qty = InputValidator.readInt(scanner, "Total Quantity", 1, 1_000_000);
            String whId = InputValidator.readString(scanner, "Warehouse ID (e.g. WH001)", false);

            LocalDate now = LocalDate.now();
            String mfgStr = InputValidator.readString(scanner, "Manufacturing Date YYYY-MM-DD (leave empty for " + now.minusMonths(1) + ")", true);
            LocalDate mfgDate = mfgStr.isEmpty() ? now.minusMonths(1) : LocalDate.parse(mfgStr);

            String expStr = InputValidator.readString(scanner, "Expiry Date YYYY-MM-DD (leave empty for " + now.plusMonths(12) + ")", true);
            LocalDate expDate = expStr.isEmpty() ? now.plusMonths(12) : LocalDate.parse(expStr);

            var batch = batchService.registerBatch(bId.isEmpty() ? null : bId, prodId, mfgDate, expDate, qty, whId);
            if (dbStorage != null) dbStorage.saveBatch(batch);
            System.out.println("  [+] Success: Batch registered -> " + batch + " [" + expiryService.classifyBatch(batch) + "]");
        } catch (Exception e) {
            System.out.println("  [!] Error: " + e.getMessage());
        }
    }

    private void handleViewBatches() {
        System.out.println("\n" + expiryService.generateExpiryReport(
                "Product Batches In Inventory (FEFO Order)",
                dataStore.getBatches().values().stream().sorted(ExpiryManagementService.FEFO_COMPARATOR).toList()));
    }

    private void handleToggleBatchBlock(Scanner scanner) {
        try {
            System.out.println("\n--- Block / Unblock Product Batch ---");
            String batchId = InputValidator.readString(scanner, "Batch ID", false);
            ProductBatch batch = batchService.findBatchById(batchId).orElse(null);
            if (batch == null) {
                System.out.println("  [!] Batch not found: " + batchId);
                return;
            }
            System.out.println("Current status: " + expiryService.classifyBatch(batch) + " (Blocked=" + batch.isBlocked() + ")");
            System.out.println("1. Block Batch");
            System.out.println("2. Unblock Batch");
            int opt = InputValidator.readInt(scanner, "Choice", 1, 2);
            batchService.setBatchBlocked(batchId, opt == 1);
            if (dbStorage != null) dbStorage.saveBatch(batch);
            System.out.println("  [+] Batch " + batchId + " updated -> " + expiryService.classifyBatch(batch));
        } catch (Exception e) {
            System.out.println("  [!] Error: " + e.getMessage());
        }
    }

    private void handleExpiryMenu(Scanner scanner) {
        while (true) {
            System.out.println("\n--------------------------------------------------------");
            System.out.println("           EXPIRY MANAGEMENT & ALERTS MENU              ");
            System.out.println("--------------------------------------------------------");
            System.out.println(" 1. Full Expiry Overview (All Batches)");
            System.out.println(" 2. View Expired Batches");
            System.out.println(" 3. View Batches Expiring Within 7 Days");
            System.out.println(" 4. View Batches Expiring Within 15 Days");
            System.out.println(" 5. View Batches Expiring Within 30 Days");
            System.out.println(" 6. View All Valid Batches (Outside Warning Period)");
            System.out.println(" 7. View Blocked Batches");
            System.out.println(" 8. Configure Warning Period (Current: " + expiryService.getWarningPeriodDays() + " days)");
            System.out.println(" 0. Back");
            System.out.println("--------------------------------------------------------");

            int opt = InputValidator.readInt(scanner, "Select option", 0, 8);
            switch (opt) {
                case 1 -> System.out.println("\n" + expiryService.generateFullExpirySummaryReport());
                case 2 -> System.out.println("\n" + expiryService.generateExpiryReport("Expired Batches", expiryService.getExpiredBatches()));
                case 3 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 7 Days", expiryService.getBatchesExpiringWithinDays(7)));
                case 4 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 15 Days", expiryService.getBatchesExpiringWithinDays(15)));
                case 5 -> System.out.println("\n" + expiryService.generateExpiryReport("Batches Expiring Within 30 Days", expiryService.getBatchesExpiringWithinDays(30)));
                case 6 -> System.out.println("\n" + expiryService.generateExpiryReport("All Valid Batches", expiryService.getValidBatches()));
                case 7 -> System.out.println("\n" + expiryService.generateExpiryReport("Blocked Batches", expiryService.getBlockedBatches()));
                case 8 -> {
                    int days = InputValidator.readInt(scanner, "Enter warning period days", 1, 365);
                    expiryService.setWarningPeriodDays(days);
                    System.out.println("  [+] Warning period updated to " + days + " days.");
                }
                case 0 -> { return; }
            }
        }
    }

    private void handleViewCrates() {
        System.out.println("\n" + stats.generateCratesCurrentTemperatureReport());
    }

    private void handleToggleSimulation() {
        if (sensorSimulator.isRunning()) {
            sensorSimulator.stop();
            System.out.println("  [*] Sensor simulation stopped.");
        } else {
            sensorSimulator.start(2000);
            System.out.println("  [*] Sensor simulation started (2-second interval).");
        }
    }

    private void handleInjectExcursion(Scanner scanner) {
        System.out.println("\n--- Inject Temperature Spike / Drop ---");
        String crateId = InputValidator.readString(scanner, "Target Crate ID (e.g. CR001)", false);
        Crate crate = crateService.findCrateById(crateId).orElse(null);
        if (crate == null) {
            System.out.println("  [!] Crate not found: " + crateId);
            return;
        }

        System.out.printf("Crate %s capability: %.1f°C to %.1f°C\n", crateId, crate.getMinTempCapability(), crate.getMaxTempCapability());
        System.out.println("1. Inject High Temperature Spike (Above range)");
        System.out.println("2. Inject Low Temperature Drop (Below range)");
        System.out.println("3. Reset to Normal");
        int opt = InputValidator.readInt(scanner, "Choose action", 1, 3);

        if (opt == 1) {
            double temp = InputValidator.readDouble(scanner, "Enter spike temperature (°C, e.g. 25.0)");
            sensorSimulator.injectSpike(crateId, temp);
            sensorSimulator.tick();
            System.out.printf("  [!] Temperature spike (%.2f°C) injected into Crate %s.\n", temp, crateId);
        } else if (opt == 2) {
            double temp = InputValidator.readDouble(scanner, "Enter drop temperature (°C, e.g. -95.0)");
            sensorSimulator.injectDrop(crateId, temp);
            sensorSimulator.tick();
            System.out.printf("  [!] Temperature drop (%.2f°C) injected into Crate %s.\n", temp, crateId);
        } else {
            sensorSimulator.injectNormal(crateId);
            sensorSimulator.tick();
            System.out.printf("  [*] Crate %s restored to normal nominal temperature.\n", crateId);
        }
    }

    private void handleSensorManagementMenu(Scanner scanner) {
        while (true) {
            System.out.println("\n--------------------------------------------------------");
            System.out.println("       SENSOR HEALTH, FAULT SIMULATION & RECOVERY       ");
            System.out.println("--------------------------------------------------------");
            System.out.println(" 1. View All Sensor Health Statuses");
            System.out.println(" 2. View Inactive Sensors");
            System.out.println(" 3. View Faulty Sensors");
            System.out.println(" 4. View Sensor Fault History");
            System.out.println(" 5. View Affected Crates & Shipments");
            System.out.println(" 6. Simulate Sensor Communication Failure (Timeout)");
            System.out.println(" 7. Simulate Invalid Sensor Output");
            System.out.println(" 8. Mark Sensor FAULTY (Hardware Failure)");
            System.out.println(" 9. Restore Sensor Communication (INACTIVE -> ACTIVE)");
            System.out.println(" 10. Maintenance Reset for FAULTY Sensor");
            System.out.println(" 11. Acknowledge / Resolve Sensor Fault");
            System.out.println(" 0. Back");
            System.out.println("--------------------------------------------------------");

            int opt = InputValidator.readInt(scanner, "Select option", 0, 11);
            switch (opt) {
                case 1 -> System.out.println("\n" + sensorHealthMonitor.generateHealthReport());
                case 2 -> System.out.println("\n" + sensorHealthMonitor.generateStatusFilteredReport(SensorStatus.INACTIVE));
                case 3 -> System.out.println("\n" + sensorHealthMonitor.generateStatusFilteredReport(SensorStatus.FAULTY));
                case 4 -> System.out.println("\n" + sensorHealthMonitor.generateSensorFaultHistoryReport());
                case 5 -> System.out.println("\n" + sensorHealthMonitor.generateAffectedCratesAndShipmentsReport());
                case 6 -> {
                    String sId = InputValidator.readString(scanner, "Sensor ID (e.g. SEN001)", false);
                    if (sensorService.findSensorById(sId).isEmpty()) {
                        System.out.println("  [!] Sensor not found: " + sId);
                    } else {
                        sensorSimulator.simulateCommunicationFailure(sId, true);
                        System.out.println("  [!] Simulated communication loss & timeout for " + sId);
                    }
                }
                case 7 -> {
                    String sId = InputValidator.readString(scanner, "Sensor ID (e.g. SEN001)", false);
                    Sensor s = sensorService.findSensorById(sId).orElse(null);
                    if (s == null) {
                        System.out.println("  [!] Sensor not found: " + sId);
                    } else {
                        int count = InputValidator.readInt(scanner, "Number of invalid outputs to send", 1, 10);
                        sensorSimulator.injectInvalidOutput(sId);
                        for (int i = 0; i < count; i++) {
                            sensorSimulator.tick();
                        }
                        System.out.printf("  [!] Sent %d invalid outputs for %s -> Status: %s (Invalid streak: %d)\n",
                                count, sId, s.getStatus(), s.getConsecutiveInvalidReadings());
                    }
                }
                case 8 -> {
                    String sId = InputValidator.readString(scanner, "Sensor ID (e.g. SEN001)", false);
                    try {
                        sensorSimulator.injectSensorFailure(sId);
                        System.out.println("  [!] Sensor " + sId + " marked FAULTY and linked shipment flagged if active.");
                    } catch (Exception e) {
                        System.out.println("  [!] Error: " + e.getMessage());
                    }
                }
                case 9 -> {
                    String sId = InputValidator.readString(scanner, "Sensor ID (e.g. SEN001)", false);
                    Sensor s = sensorService.findSensorById(sId).orElse(null);
                    if (s == null) {
                        System.out.println("  [!] Sensor not found: " + sId);
                    } else if (s.getStatus() == SensorStatus.FAULTY) {
                        System.out.println("  [!] Sensor " + sId + " is FAULTY. Use option 10 (Maintenance Reset) instead.");
                    } else {
                        sensorSimulator.restoreCommunication(sId);
                        System.out.println("  [+] Communication restored for " + sId + " -> Status: " + s.getStatus());
                    }
                }
                case 10 -> {
                    String sId = InputValidator.readString(scanner, "Sensor ID to maintenance-reset", false);
                    String tech = InputValidator.readString(scanner, "Technician / Operator Name", false);
                    String note = InputValidator.readString(scanner, "Maintenance Note", true);
                    try {
                        sensorSimulator.clearInvalidOutput(sId);
                        sensorHealthMonitor.resetFaultySensor(sId, tech, note);
                        System.out.println("  [+] Sensor " + sId + " maintenance-reset to ACTIVE. Any flagged shipment remains flagged until acknowledged.");
                    } catch (Exception e) {
                        System.out.println("  [!] Error: " + e.getMessage());
                    }
                }
                case 11 -> {
                    System.out.println("\n" + sensorHealthMonitor.generateSensorFaultHistoryReport());
                    String fId = InputValidator.readString(scanner, "Fault ID to acknowledge (e.g. FLT001)", false);
                    String op = InputValidator.readString(scanner, "Reviewed By (Operator Name)", false);
                    System.out.println("Clear linked shipment inspection flag if sensor is recovered? (1: Yes, 2: No)");
                    int clr = InputValidator.readInt(scanner, "Choice", 1, 2);
                    try {
                        var ack = sensorHealthMonitor.acknowledgeFault(fId, op, clr == 1);
                        System.out.println("  [+] Fault acknowledged: " + ack);
                    } catch (Exception e) {
                        System.out.println("  [!] Error: " + e.getMessage());
                    }
                }
                case 0 -> { return; }
            }
        }
    }
}
