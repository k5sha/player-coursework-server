package ua.kpi.musicplayer.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Конфігурація сервера: порт, каталог media/ та шлях до SQLite-бази.
 *
 * <p>Читається з application.properties поруч із застосунком,
 * config/application.properties, ~/.musicplayer/application.properties
 * та з аргументів --port, --media, --db.</p>
 */
public final class AppConfig {

    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_DB_PATH = "tracks.db";
    public static final String DEFAULT_MEDIA_DIR = "media";

    private static final String USER_CONFIG_DIR = ".musicplayer";
    private static final String CONFIG_FILE_NAME = "application.properties";

    private final Map<String, String> values;
    private final Path userConfigFile;

    private AppConfig(Map<String, String> values, Path userConfigFile) {
        this.values = new LinkedHashMap<>(values);
        this.userConfigFile = userConfigFile;
    }

    public static AppConfig load(String[] args) {
        Map<String, String> cli = parseArguments(args);
        Path userConfig = defaultUserConfigFile();
        Properties properties = new Properties();

        String explicitConfig = cli.get("config");
        if (explicitConfig != null && !explicitConfig.isBlank()) {
            loadIfExists(properties, Path.of(expand(explicitConfig)));
        } else {
            loadIfExists(properties, Path.of("application.properties"));
            loadIfExists(properties, Path.of("config", "application.properties"));
            loadIfExists(properties, userConfig);
        }

        Map<String, String> values = new LinkedHashMap<>();
        for (String name : properties.stringPropertyNames()) {
            values.put(name, properties.getProperty(name));
        }
        values.putAll(cli);
        return new AppConfig(values, userConfig);
    }

    public int port() {
        String value = values.getOrDefault("server.port", values.getOrDefault("port", ""));
        if (value.isBlank()) {
            return DEFAULT_PORT;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 && parsed <= 65535 ? parsed : DEFAULT_PORT;
        } catch (NumberFormatException e) {
            return DEFAULT_PORT;
        }
    }

    public Path mediaDir() {
        return pathValue(values.getOrDefault("media.dir", values.getOrDefault("media", "")),
                Path.of(DEFAULT_MEDIA_DIR));
    }

    public Path dbPath() {
        return pathValue(values.getOrDefault("db.path", values.getOrDefault("db", "")),
                Path.of(DEFAULT_DB_PATH));
    }

    public Path userConfigFile() {
        return userConfigFile;
    }

    public String summary() {
        return "port=" + port() + ", media=" + mediaDir() + ", db=" + dbPath()
                + ", config=" + userConfigFile;
    }

    private Path pathValue(String value, Path fallback) {
        if (value == null || value.isBlank()) {
            return fallback.toAbsolutePath().normalize();
        }
        try {
            return Path.of(expand(value)).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            System.err.println("[CONFIG] Некоректний шлях: " + value
                    + " — використано " + fallback);
            return fallback.toAbsolutePath().normalize();
        }
    }

    private static String expand(String value) {
        String home = System.getProperty("user.home", "");
        return value.replace("${user.home}", home)
                .replace("~", home);
    }

    private static Map<String, String> parseArguments(String[] args) {
        Map<String, String> result = new LinkedHashMap<>();
        if (args == null) {
            return result;
        }
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if (argument == null || !argument.startsWith("--")) {
                continue;
            }
            String body = argument.substring(2);
            int equals = body.indexOf('=');
            if (equals >= 0) {
                result.put(body.substring(0, equals), body.substring(equals + 1));
            } else if (index + 1 < args.length && !args[index + 1].startsWith("--")) {
                result.put(body, args[++index]);
            } else {
                result.put(body, "true");
            }
        }
        return result;
    }

    private static void loadIfExists(Properties properties, Path file) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException e) {
            System.err.println("[CONFIG] Не вдалося прочитати " + file + ": " + e.getMessage());
        }
    }

    private static Path defaultUserConfigFile() {
        return Path.of(System.getProperty("user.home"), USER_CONFIG_DIR, CONFIG_FILE_NAME)
                .toAbsolutePath()
                .normalize();
    }
}
