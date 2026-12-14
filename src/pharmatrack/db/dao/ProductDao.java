package pharmatrack.db.dao;

import pharmatrack.temperature.model.PharmaceuticalProduct;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class ProductDao {
    private static final String UPSERT_SQL = """
            INSERT INTO pharmaceutical_products
                (product_id, name, category, description, policy_id, active)
            VALUES (?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                name = VALUES(name),
                category = VALUES(category),
                description = VALUES(description),
                policy_id = VALUES(policy_id),
                active = VALUES(active)
            """;

    public void upsert(Connection conn, PharmaceuticalProduct product) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, product.getProductId());
            ps.setString(2, product.getName());
            ps.setString(3, product.getCategory());
            ps.setString(4, product.getDescription());
            ps.setString(5, product.getPolicyId());
            ps.setBoolean(6, product.isActive());
            ps.executeUpdate();
        }
    }

    public List<PharmaceuticalProduct> findAll(Connection conn) throws SQLException {
        List<PharmaceuticalProduct> list = new ArrayList<>();
        String sql = "SELECT product_id, name, category, description, policy_id, active FROM pharmaceutical_products";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new PharmaceuticalProduct(
                        rs.getString("product_id"),
                        rs.getString("name"),
                        rs.getString("category"),
                        rs.getString("description"),
                        rs.getString("policy_id"),
                        rs.getBoolean("active")
                ));
            }
        }
        return list;
    }
}
