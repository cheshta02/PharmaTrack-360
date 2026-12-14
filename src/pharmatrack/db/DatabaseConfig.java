package pharmatrack.db;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Loads MySQL JDBC connection settings from config/db.properties or environment variables.
 * Never hardcodes database passwords.
 */
public class DatabaseConfig {
    private static final String DEFAULT_CONFIG_PATH = "config/db.properties";
    private static final String DEFAULT_URL =
            "jdbc:mysql://localhost:3306/pharmatrack360?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    private final String url;
    private final String username;
    private final String password;

    public DatabaseConfig(String url, String username, String password) {
        this.url = url;
        this.username = username;
        this.password = password;
    }

    public static DatabaseConfig load() {
        return load(DEFAULT_CONFIG_PATH);
    }

    public static DatabaseConfig load(String propertiesFilePath) {
        Properties props = new Properties();
        Path path = Paths.get(propertiesFilePath != null ? propertiesFilePath : DEFAULT_CONFIG_PATH);
        if (Files.exists(path)) {
            try (InputStream in = new FileInputStream(path.toFile())) {
                props.load(in);
            } catch (IOException e) {
                System.err.println("Warning: Could not read " + path + ": " + e.getMessage());
            }
        }

        String envUrl = System.getenv("PHARMATRACK_DB_URL");
        String envUser = System.getenv("PHARMATRACK_DB_USER");
        String envPass = System.getenv("PHARMATRACK_DB_PASSWORD");

        String url = notBlank(envUrl) ? envUrl.trim() : props.getProperty("db.url", DEFAULT_URL).trim();
        String user = notBlank(envUser) ? envUser.trim() : props.getProperty("db.username", "").trim();
        String pass = envPass != null ? envPass : props.getProperty("db.password", "");

        return new DatabaseConfig(url, user, pass);
    }

    public String getUrl() {
        return url;
    }

    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public boolean isConfigured() {
        return notBlank(url) && notBlank(username);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
