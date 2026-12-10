package net.gerkovger.mozi.util;

import javax.swing.KeyStroke;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Properties;

public final class Configuration {
    private static final Path CONFIG_DIRECTORY = resolveConfigDirectory();
    private static final Path CONFIG_FILE = CONFIG_DIRECTORY.resolve("mozi.properties");
    private static volatile Properties properties = loadProperties();
    private Configuration() {}

    private static Path resolveConfigDirectory() {
        var home = System.getenv("MOZI_HOME");
        if (home == null || home.isBlank()) {
            return Path.of(System.getProperty("user.home"), ".mozi").toAbsolutePath().normalize();
        }
        return resolvePath(home.strip(), Path.of(System.getProperty("user.dir")));
    }

    private static Path resolvePath(String value, Path baseDirectory) {
        if (value.equals("~")) value = System.getProperty("user.home");
        else if (value.startsWith("~/")) value = System.getProperty("user.home") + value.substring(1);
        var path = Path.of(value);
        return (path.isAbsolute() ? path : baseDirectory.resolve(path)).toAbsolutePath().normalize();
    }

    private static Properties loadProperties() {
        try {
            Files.createDirectories(CONFIG_DIRECTORY);
            if (Files.notExists(CONFIG_FILE)) createDefaultConfiguration();
            var result = new Properties();
            try (var reader = Files.newBufferedReader(CONFIG_FILE, StandardCharsets.UTF_8)) {
                result.load(reader);
            }
            System.out.printf("[CONFIG] MOZI_HOME: %s%n", CONFIG_DIRECTORY);
            System.out.printf("[CONFIG] Loaded %d properties from %s%n", result.size(), CONFIG_FILE);
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load configuration: " + CONFIG_FILE, e);
        }
    }

    private static void createDefaultConfiguration() throws IOException {
        var defaults = """
                # Mozi configuration
                mozi.database.path=mozi.db
                mozi.tmdb.poster.cache=posters
                mozi.local.poster.cache=local-posters
                mozi.screenshot.cache=screenshots
                mozi.cache.lifetime.days=30
                mozi.collections=movies
                mozi.collection.movies.title=Filmek
                mozi.collection.movies.root=/home/gerger/nasi/puding
                mozi.collection.movies.minimumRunningTime=45
                mozi.collection.movies.allowEmpty=false
                # mozi.collection.movies.cover=collections/movies.jpg
                mozi.window.width=1200
                mozi.window.height=800
                mozi.window.kiosk=false
                mozi.margin.top=0
                mozi.margin.bottom=0
                mozi.margin.left=40
                mozi.margin.right=40
                mozi.poster.width=160
                mozi.poster.height=240
                mozi.grid.gap=16
                mozi.collection.poster.width=240
                mozi.collection.poster.height=360
                mozi.collection.grid.gap=24
                mozi.color.background=#181818
                mozi.color.card=#242424
                mozi.color.poster=#303030
                mozi.color.selection.background=#41371E
                mozi.color.selection=#FFC83C
                mozi.key.up=UP,KP_UP,NUMPAD8
                mozi.key.down=DOWN,KP_DOWN,NUMPAD2
                mozi.key.left=LEFT,KP_LEFT,NUMPAD4
                mozi.key.right=RIGHT,KP_RIGHT,NUMPAD6
                mozi.key.play=ENTER
                mozi.key.back=ESCAPE
                mozi.local.metadata.enabled=true
                mozi.local.metadata.prefer=true
                mozi.local.poster.maxWidth=1000
                mozi.local.poster.maxHeight=1500
                """;
        Files.writeString(CONFIG_FILE, defaults, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        System.out.printf("[CONFIG] Created default configuration: %s%n", CONFIG_FILE);
    }

    public static synchronized void reload() { properties = loadProperties(); }
    public static Path getMoziHome() { return CONFIG_DIRECTORY; }
    public static Path getConfigDirectory() { return CONFIG_DIRECTORY; }
    public static Path getConfigFile() { return CONFIG_FILE; }
    public static boolean contains(String key) { return properties.containsKey(key); }
    public static String getString(String key, String defaultValue) {
        var value = properties.getProperty(key);
        return value == null || value.isBlank() ? defaultValue : value.strip();
    }
    public static int getInt(String key, int defaultValue) {
        var value = getString(key, null);
        if (value == null) return defaultValue;
        try { return Integer.parseInt(value); }
        catch (NumberFormatException e) { throw invalidValue(key, value, "integer", e); }
    }
    public static int getInt(String key, int defaultValue, int minimum, int maximum) {
        var value = getInt(key, defaultValue);
        if (value < minimum || value > maximum) {
            throw invalidValue(key, Integer.toString(value), "integer between " + minimum + " and " + maximum, null);
        }
        return value;
    }
    public static long getLong(String key, long defaultValue) {
        var value = getString(key, null);
        if (value == null) return defaultValue;
        try { return Long.parseLong(value); }
        catch (NumberFormatException e) { throw invalidValue(key, value, "long", e); }
    }
    public static double getDouble(String key, double defaultValue) {
        var value = getString(key, null);
        if (value == null) return defaultValue;
        try {
            var result = Double.parseDouble(value);
            if (!Double.isFinite(result)) throw new NumberFormatException("Value must be finite");
            return result;
        } catch (NumberFormatException e) { throw invalidValue(key, value, "double", e); }
    }
    public static boolean getBoolean(String key, boolean defaultValue) {
        var value = getString(key, null);
        if (value == null) return defaultValue;
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw invalidValue(key, value, "boolean (true or false)", null);
    }
    public static Path getPath(String key, String defaultValue) {
        var value = getString(key, defaultValue);
        return value == null || value.isBlank() ? null : resolvePath(value, CONFIG_DIRECTORY);
    }
    public static Color getColor(String key, String defaultValue) {
        var value = getString(key, defaultValue);
        try { return Color.decode(value); }
        catch (NumberFormatException e) { throw invalidValue(key, value, "color", e); }
    }
    public static KeyStroke getKeyStroke(String key, String defaultValue) {
        var value = getString(key, defaultValue);
        var stroke = KeyStroke.getKeyStroke(value);
        if (stroke == null) throw invalidValue(key, value, "keystroke", null);
        return stroke;
    }
    public static Duration getSeconds(String key, long defaultValue) { return Duration.ofSeconds(getLong(key, defaultValue)); }
    public static Duration getMinutes(String key, long defaultValue) { return Duration.ofMinutes(getLong(key, defaultValue)); }
    public static Duration getDays(String key, long defaultValue) { return Duration.ofDays(getLong(key, defaultValue)); }
    private static IllegalArgumentException invalidValue(String key, String value, String expectedType, Throwable cause) {
        return new IllegalArgumentException("Invalid configuration property '%s': '%s'. Expected %s.".formatted(key, value, expectedType), cause);
    }
}
