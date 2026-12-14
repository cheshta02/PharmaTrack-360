package pharmatrack.db.dao;

import pharmatrack.db.JdbcUtils;
import pharmatrack.temperature.model.ProductBatch;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class ProductBatchDao {
    private static final String UPSERT_SQL = """
            INSERT INTO product_batches
                (batch_id, product_id, warehouse_id, mfg_date, expiry_date, total_quantity, reserved_quantity, blocked)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                product_id = VALUES(product_id),
                warehouse_id = VALUES(warehouse_id),
                mfg_date = VALUES(mfg_date),
                expiry_date = VALUES(expiry_date),
                total_quantity = VALUES(total_quantity),
                reserved_quantity = VALUES(reserved_quantity),
                blocked = VALUES(blocked)
            """;

    public void upsert(Connection conn, ProductBatch batch) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, batch.getBatchId());
            ps.setString(2, batch.getProductId());
            ps.setString(3, batch.getWarehouseId());
            JdbcUtils.setDateOrNull(ps, 4, batch.getMfgDate());
            JdbcUtils.setDateOrNull(ps, 5, batch.getExpiryDate());
            ps.setInt(6, batch.getTotalQuantity());
            ps.setInt(7, batch.getReservedQuantity());
            ps.setBoolean(8, batch.isBlocked());
            ps.executeUpdate();
        }
    }

    public List<ProductBatch> findAll(Connection conn) throws SQLException {
        List<ProductBatch> list = new ArrayList<>();
        String sql = "SELECT batch_id, product_id, warehouse_id, mfg_date, expiry_date, total_quantity, reserved_quantity, blocked FROM product_batches ORDER BY expiry_date, mfg_date, batch_id";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new ProductBatch(
                        rs.getString("batch_id"),
                        rs.getString("product_id"),
                        JdbcUtils.getLocalDate(rs, "mfg_date"),
                        JdbcUtils.getLocalDate(rs, "expiry_date"),
                        rs.getInt("total_quantity"),
                        rs.getInt("reserved_quantity"),
                        rs.getString("warehouse_id"),
                        rs.getBoolean("blocked")
                ));
            }
        }
        return list;
    }
}
