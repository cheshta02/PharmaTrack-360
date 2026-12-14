package pharmatrack.ui;

import pharmatrack.common.util.InputValidator;
import pharmatrack.db.DatabaseStorageService;
import pharmatrack.integration.TemperatureShipmentBridge;
import pharmatrack.logistics.service.VehicleService;
import pharmatrack.logistics.service.WarehouseInventoryService;
import pharmatrack.logistics.service.WarehouseService;
import pharmatrack.storage.FileStorageService;
import pharmatrack.storage.InMemoryDataStore;
import pharmatrack.temperature.service.ExpiryManagementService;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Scanner;

public class MainMenu {
    private final InMemoryDataStore dataStore;
    private final TemperatureMenu temperatureMenu;
    private final LogisticsMenu logisticsMenu;
    private final ReportMenu reportMenu;
    private final FileStorageService fileStorageService;
    private final WarehouseService warehouseService;
    private final WarehouseInventoryService inventoryService;
    private final VehicleService vehicleService;
    private final DatabaseStorageService dbStorage;
    private final TemperatureShipmentBridge bridge;
    private final ExpiryManagementService expiryService;

    public MainMenu(InMemoryDataStore dataStore,
                    TemperatureMenu temperatureMenu,
                    LogisticsMenu logisticsMenu,
                    ReportMenu reportMenu,
                    FileStorageService fileStorageService,
                    WarehouseService warehouseService,
                    WarehouseInventoryService inventoryService,
                    VehicleService vehicleService) {
        this(dataStore, temperatureMenu, logisticsMenu, reportMenu, fileStorageService,
                warehouseService, inventoryService, vehicleService, null, null, null);
    }

    public MainMenu(InMemoryDataStore dataStore,
                    TemperatureMenu temperatureMenu,
                    LogisticsMenu logisticsMenu,
                    ReportMenu reportMenu,
                    FileStorageService fileStorageService,
                    WarehouseService warehouseService,
                    WarehouseInventoryService inventoryService,
                    VehicleService vehicleService,
                    DatabaseStorageService dbStorage,
                    TemperatureShipmentBridge bridge,
                    ExpiryManagementService expiryService) {
        this.dataStore = dataStore;
        this.temperatureMenu = temperatureMenu;
        this.logisticsMenu = logisticsMenu;
        this.reportMenu = reportMenu;
        this.fileStorageService = fileStorageService;
        this.warehouseService = warehouseService;
        this.inventoryService = inventoryService;
        this.vehicleService = vehicleService;
        this.dbStorage = dbStorage;
        this.bridge = bridge;
        this.expiryService = expiryService;
    }

    public void run(Scanner scanner) {
        while (true) {
            System.out.println("\n========================================================");
            System.out.println("                   PHARMATRACK 360                      ");
            System.out.println("  Cold-Chain Temperature Intelligence & Logistics System");
            if (dbStorage != null) {
                System.out.println("  Storage Mode: " + (dbStorage.isDbActive() ? "MySQL JDBC (ACTIVE)" : "Offline / JSON Fallback"));
            }
            System.out.println("========================================================");
            System.out.println(" 1. Temperature Intelligence");
            System.out.println(" 2. Shipment & Logistics Operations");
            System.out.println(" 3. Warehouse Management & Inventories");
            System.out.println(" 4. Vehicle Fleet Management");
            System.out.println(" 5. Alerts and Reports");
            System.out.println(" 6. Save Data to JSON Files");
            System.out.println(" 7. Load Data from JSON Files");
            System.out.println("8. Save All Data to MySQL Database");
            System.out.println("9. Reload Data from MySQL Database");
            System.out.println("10. Test MySQL Database Connection");
            System.out.println(" 0. Exit System");
            System.out.println("========================================================");

            int choice = InputValidator.readInt(scanner, "Select option", 0, 10);
            switch (choice) {
                case 1 -> temperatureMenu.display(scanner);
                case 2 -> logisticsMenu.display(scanner);
                case 3 -> handleWarehouseManagement();
                case 4 -> handleVehicleManagement();
                case 5 -> reportMenu.display(scanner);
                case 6 -> handleSaveData();
                case 7 -> handleLoadData();
                case 8 -> handleSaveDatabase();
                case 9-> handleLoadDatabase();
                case 10 -> handleTestDatabaseConnection();
                case 0 -> {
                    System.out.println("\nExiting PharmaTrack 360. Goodbye.");
                    return;
                }
            }
        }
    }

    private void handleWarehouseManagement() {
        System.out.println("\n--- Regional Distribution Warehouses (Total 5) ---");
        for (var wh : warehouseService.getAllWarehouses()) {
            System.out.println(inventoryService.generateInventoryReport(wh.getWarehouseId()));
        }
    }

    private void handleVehicleManagement() {
        System.out.println("\n--- Fleet Transport Vehicles (Total 25, 5 per Warehouse) ---");
        System.out.printf("%-10s %-16s %-10s %-12s %-10s %-18s\n",
                "VehicleID", "Registration", "Home WH", "Max Crates", "Status", "Current Trip");
        System.out.println("-----------------------------------------------------------------------------------");
        for (var v : vehicleService.getAllVehicles()) {
            System.out.printf("%-10s %-16s %-10s %-12d %-10s %-18s\n",
                    v.getVehicleId(), v.getRegistrationNumber(), v.getHomeWarehouseId(),
                    v.getMaxCrateCapacity(), v.getStatus(),
                    v.getCurrentTripId() != null ? v.getCurrentTripId() : "None");
        }
    }

    private void handleSaveData() {
        try {
            fileStorageService.saveAll(dataStore);
            System.out.println("  [+] All domain data exported successfully to ./data/ directory.");
        } catch (IOException e) {
            System.out.println("  [!] Failed to save JSON data: " + e.getMessage());
        }
    }

    private void handleLoadData() {
        try {
            fileStorageService.loadAll(dataStore);
            DatabaseStorageService.syncIdGenerators(dataStore);
            if (bridge != null) bridge.rebuildFromStore();
            if (expiryService != null) expiryService.syncAlertHistoryFromEvents();
            System.out.println("  [+] Data successfully imported from ./data/ directory.");
        } catch (IOException e) {
            System.out.println("  [!] Failed to load JSON data: " + e.getMessage());
        }
    }

    private void handleSaveDatabase() {
        if (dbStorage == null) {
            System.out.println("  [!] Database service is not initialized.");
            return;
        }
        try {
            if (!dbStorage.testAndActivate()) {
                System.out.println("  [!] Cannot connect to MySQL. Check config/db.properties and MySQL Connector/J classpath.");
                return;
            }
            dbStorage.saveAll(dataStore);
            System.out.println("  [+] All domain data synchronized to MySQL database successfully.");
        } catch (SQLException e) {
            System.out.println("  [!] Failed to save to MySQL: " + e.getMessage());
        }
    }

    private void handleLoadDatabase() {
        if (dbStorage == null) {
            System.out.println("  [!] Database service is not initialized.");
            return;
        }
        try {
            if (!dbStorage.testAndActivate()) {
                System.out.println("  [!] Cannot connect to MySQL. Check config/db.properties and MySQL Connector/J classpath.");
                return;
            }
            dbStorage.loadAll(dataStore);
            if (bridge != null) bridge.rebuildFromStore();
            if (expiryService != null) expiryService.syncAlertHistoryFromEvents();
            System.out.println("  [+] Data reloaded from MySQL database successfully.");
        } catch (SQLException e) {
            System.out.println("  [!] Failed to load from MySQL: " + e.getMessage());
        }
    }

    private void handleTestDatabaseConnection() {
        if (dbStorage == null) {
            System.out.println("  [!] Database service is not initialized.");
            return;
        }
        try (var conn = dbStorage.getConnectionManager().getConnection()) {
            dbStorage.setDbActive(true);
            System.out.println("  [+] Connected to MySQL: " + conn.getMetaData().getDatabaseProductName()
                    + " " + conn.getMetaData().getDatabaseProductVersion());
        } catch (SQLException e) {
            dbStorage.setDbActive(false);
            System.out.println("  [!] MySQL connection failed: " + e.getMessage());
        }
    }
}
