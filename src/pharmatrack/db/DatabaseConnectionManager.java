package pharmatrack.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Manages Core JDBC connections and explicit SQL transactions for MySQL 8.x.
 */
public class DatabaseConnectionManager {
    private static final String MYSQL_DRIVER_CLASS = "com.mysql.cj.jdbc.Driver";

    private final DatabaseConfig config;
    private boolean driverLoaded = false;

    public DatabaseConnectionManager(DatabaseConfig config) {
        this.config = config;
    }

    public DatabaseConfig getConfig() {
        return config;
    }

    private void ensureDriverLoaded() throws SQLException {
        if (driverLoaded) return;
        try {
            Class.forName(MYSQL_DRIVER_CLASS);
            driverLoaded = true;
        } catch (ClassNotFoundException e) {
            throw new SQLException(
                    "MySQL Connector/J driver not found on classpath. Pass mysql-connector-j-*.jar via -cp when running Java.",
                    e);
        }
    }

    public Connection getConnection() throws SQLException {
        if (!config.isConfigured()) {
            throw new SQLException("Database username/URL is not configured in config/db.properties.");
        }
        ensureDriverLoaded();
        return DriverManager.getConnection(config.getUrl(), config.getUsername(), config.getPassword());
    }

    public boolean testConnection() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT 1")) {
            return rs.next();
        } catch (SQLException e) {
            return false;
        }
    }

    @FunctionalInterface
    public interface TransactionWork<T> {
        T execute(Connection conn) throws SQLException;
    }

    @FunctionalInterface
    public interface VoidTransactionWork {
        void execute(Connection conn) throws SQLException;
    }

    public <T> T executeInTransaction(TransactionWork<T> work) throws SQLException {
        try (Connection conn = getConnection()) {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.execute(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                throw ex;
            } finally {
                try {
                    conn.setAutoCommit(previousAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        }
    }

    public void executeInTransaction(VoidTransactionWork work) throws SQLException {
        executeInTransaction(conn -> {
            work.execute(conn);
            return null;
        });
    }
}
