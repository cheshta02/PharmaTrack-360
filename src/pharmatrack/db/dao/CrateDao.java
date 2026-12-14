package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.temperature.model.Crate;
import pharmatrack.temperature.model.CrateStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class CrateDao {
    private static final String UPSERT_SQL = """
            INSERT INTO crates
                (crate_id, min_temp_capability, max_temp_capability, capacity_liters, warehouse_id,
                 assigned_sensor_id, status, current_trip_id, current_shipment_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                min_temp_capability = VALUES(min_temp_capability),
                max_temp_capability = VALUES(max_temp_capability),
                capacity_liters = VALUES(capacity_liters),
                warehouse_id = VALUES(warehouse_id),
                assigned_sensor_id = VALUES(assigned_sensor_id),
                status = VALUES(status),
                current_trip_id = VALUES(current_trip_id),
                current_shipment_id = VALUES(current_shipment_id)
            """;

    public void upsert(Connection conn, Crate crate) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, crate.getCrateId());
            ps.setDouble(2, crate.getMinTempCapability());
            ps.setDouble(3, crate.getMaxTempCapability());
            ps.setDouble(4, crate.getCapacityLiters());
            ps.setString(5, crate.getWarehouseId());
            JdbcUtils.setStringOrNull(ps, 6, crate.getAssignedSensorId());
            ps.setString(7, crate.getStatus().name());
            JdbcUtils.setStringOrNull(ps, 8, crate.getCurrentTripId());
            JdbcUtils.setStringOrNull(ps, 9, crate.getCurrentShipmentId());
            ps.executeUpdate();
        }
    }

    public List<Crate> findAll(Connection conn) throws SQLException {
        List<Crate> list = new ArrayList<>();
        String sql = "SELECT crate_id, min_temp_capability, max_temp_capability, capacity_liters, warehouse_id, assigned_sensor_id, status, current_trip_id, current_shipment_id FROM crates";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Crate(
                        rs.getString("crate_id"),
                        rs.getDouble("min_temp_capability"),
                        rs.getDouble("max_temp_capability"),
                        rs.getDouble("capacity_liters"),
                        rs.getString("warehouse_id"),
                        rs.getString("assigned_sensor_id"),
                        CrateStatus.valueOf(rs.getString("status")),
                        rs.getString("current_trip_id"),
                        rs.getString("current_shipment_id")
                ));
            }
        }
        return list;
    }
}
