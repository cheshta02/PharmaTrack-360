package pharmatrack.db.dao;

import pharmatrack.logistics.model.Warehouse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class WarehouseDao {
    private static final String UPSERT_SQL = """
            INSERT INTO warehouses (warehouse_id, name, city, latitude, longitude)
            VALUES (?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                name = VALUES(name),
                city = VALUES(city),
                latitude = VALUES(latitude),
                longitude = VALUES(longitude)
            """;

    public void upsert(Connection conn, Warehouse wh) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, wh.getWarehouseId());
            ps.setString(2, wh.getName());
            ps.setString(3, wh.getCity());
            ps.setDouble(4, wh.getLatitude());
            ps.setDouble(5, wh.getLongitude());
            ps.executeUpdate();
        }
    }

    public List<Warehouse> findAll(Connection conn) throws SQLException {
        List<Warehouse> list = new ArrayList<>();
        String sql = "SELECT warehouse_id, name, city, latitude, longitude FROM warehouses";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new Warehouse(
                        rs.getString("warehouse_id"),
                        rs.getString("name"),
                        rs.getString("city"),
                        rs.getDouble("latitude"),
                        rs.getDouble("longitude")
                ));
            }
        }
        return list;
    }
}
