package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.logistics.model.Vehicle;
import pharmatrack.logistics.model.VehicleStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class VehicleDao {
    private static final String UPSERT_SQL = """
            INSERT INTO vehicles
                (vehicle_id, registration_number, home_warehouse_id, max_crate_capacity, status,
                 supported_capabilities, current_trip_id, last_known_location)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                registration_number = VALUES(registration_number),
                home_warehouse_id = VALUES(home_warehouse_id),
                max_crate_capacity = VALUES(max_crate_capacity),
                status = VALUES(status),
                supported_capabilities = VALUES(supported_capabilities),
                current_trip_id = VALUES(current_trip_id),
                last_known_location = VALUES(last_known_location)
            """;

    public void upsert(Connection conn, Vehicle vehicle) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, vehicle.getVehicleId());
            ps.setString(2, vehicle.getRegistrationNumber());
            ps.setString(3, vehicle.getHomeWarehouseId());
            ps.setInt(4, vehicle.getMaxCrateCapacity());
            ps.setString(5, vehicle.getStatus().name());
            ps.setString(6, String.join(",", vehicle.getSupportedCapabilities()));
            JdbcUtils.setStringOrNull(ps, 7, vehicle.getCurrentTripId());
            JdbcUtils.setStringOrNull(ps, 8, vehicle.getLastKnownLocation());
            ps.executeUpdate();
        }
    }

    public List<Vehicle> findAll(Connection conn) throws SQLException {
        List<Vehicle> list = new ArrayList<>();
        String sql = "SELECT vehicle_id, registration_number, home_warehouse_id, max_crate_capacity, status, supported_capabilities, current_trip_id, last_known_location FROM vehicles";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String capsRaw = rs.getString("supported_capabilities");
                Set<String> caps = new HashSet<>();
                if (capsRaw != null && !capsRaw.trim().isEmpty()) {
                    Arrays.stream(capsRaw.split(","))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .forEach(caps::add);
                }
                list.add(new Vehicle(
                        rs.getString("vehicle_id"),
                        rs.getString("registration_number"),
                        rs.getString("home_warehouse_id"),
                        rs.getInt("max_crate_capacity"),
                        VehicleStatus.valueOf(rs.getString("status")),
                        caps,
                        rs.getString("current_trip_id"),
                        rs.getString("last_known_location")
                ));
            }
        }
        return list;
    }
}
