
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

    private static final Path CONFIG_DIRECTORY = Path.of(
            System.getProperty("user.home"),
            ".mozi"
    );

    private static final Path CONFIG_FILE =
            CONFIG_DIRECTORY.resolve("mozi.properties");

    private static volatile Properties properties = load();

    private Configuration() {
    }

    private static Properties load() {

        var result = new Properties();

        try {

            Files.createDirectories(CONFIG_DIRECTORY);

            if (Files.notExists(CONFIG_FILE)) {

                Files.writeString(
                        CONFIG_FILE,
                        """
                        # Mozi configuration
                        # Missing properties use default values.

                        mozi.kiosk=false
                        mozi.window.width=1200
                        mozi.window.height=800

                        mozi.margin.top=0
                        mozi.margin.bottom=0
                        mozi.margin.left=40
                        mozi.margin.right=40

                        mozi.grid.gap=16
                        mozi.poster.width=160
                        mozi.poster.height=240

                        mozi.selection.color=#FFC83C
                        mozi.selection.background=#41371E
                        mozi.grid.background=#181818
                        mozi.card.background=#242424
                        mozi.poster.background=#303030

                        mozi.key.up=UP
                        mozi.key.down=DOWN
                        mozi.key.left=LEFT
                        mozi.key.right=RIGHT
                        mozi.key.play=ENTER
                        """,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE_NEW
                );
            }

            try (var reader = Files.newBufferedReader(
                    CONFIG_FILE,
                    StandardCharsets.UTF_8
            )) {

                result.load(reader);
            }

            System.out.printf(
                    "[CONFIG] Loaded %d properties from %s%n",
                    result.size(),
                    CONFIG_FILE
            );

            return result;

        } catch (IOException e) {

            throw new IllegalStateException(
                    "Cannot load configuration: " + CONFIG_FILE,
                    e
            );
        }
    }

    public static synchronized void reload() {

        properties = load();
    }

    public static Path getConfigFile() {

        return CONFIG_FILE;
    }

    public static Path getConfigDirectory() {

        return CONFIG_DIRECTORY;
    }

    public static boolean contains(String key) {

        return properties.containsKey(key);
    }

    public static String getString(
            String key,
            String defaultValue
    ) {

        var value = properties.getProperty(key);

        return value != null
                ? value.strip()
                : defaultValue;
    }

    public static int getInt(
            String key,
            int defaultValue
    ) {

        var value = getString(
                key,
                Integer.toString(defaultValue)
        );

        try {

            return Integer.parseInt(value);

        } catch (NumberFormatException e) {

            throw invalidValue(key, value, "integer", e);
        }
    }

    public static int getInt(
            String key,
            int defaultValue,
            int minimum,
            int maximum
    ) {

        int value = getInt(key, defaultValue);

        if (value < minimum || value > maximum) {

            throw invalidValue(
                    key,
                    Integer.toString(value),
                    "integer between "
                            + minimum + " and " + maximum,
                    null
            );
        }

        return value;
    }

    public static long getLong(
            String key,
            long defaultValue
    ) {

        var value = getString(
                key,
                Long.toString(defaultValue)
        );

        try {

            return Long.parseLong(value);

        } catch (NumberFormatException e) {

            throw invalidValue(key, value, "long", e);
        }
    }

    public static double getDouble(
            String key,
            double defaultValue
    ) {

        var value = getString(
                key,
                Double.toString(defaultValue)
        );

        try {

            return Double.parseDouble(value);

        } catch (NumberFormatException e) {

            throw invalidValue(key, value, "double", e);
        }
    }

    public static boolean getBoolean(
            String key,
            boolean defaultValue
    ) {

        var value = getString(
                key,
                Boolean.toString(defaultValue)
        );

        if ("true".equalsIgnoreCase(value)) {
            return true;
        }

        if ("false".equalsIgnoreCase(value)) {
            return false;
        }

        throw invalidValue(
                key,
                value,
                "true or false",
                null
        );
    }

    public static Path getPath(
            String key,
            String defaultValue
    ) {

        var value = getString(key, defaultValue);

        if (value.equals("~")) {

            value = System.getProperty("user.home");

        } else if (value.startsWith("~/")) {

            value = System.getProperty("user.home")
                    + value.substring(1);
        }

        return Path.of(value)
                .toAbsolutePath()
                .normalize();
    }

    public static Color getColor(
            String key,
            String defaultValue
    ) {

        var value = getString(key, defaultValue);

        try {

            return Color.decode(value);

        } catch (NumberFormatException e) {

            throw invalidValue(key, value, "color", e);
        }
    }

    public static KeyStroke getKeyStroke(
            String key,
            String defaultValue
    ) {

        var value = getString(key, defaultValue);

        var keyStroke = KeyStroke.getKeyStroke(value);

        if (keyStroke == null) {

            throw invalidValue(
                    key,
                    value,
                    "Swing KeyStroke",
                    null
            );
        }

        return keyStroke;
    }

    public static Duration getSeconds(
            String key,
            long defaultValue
    ) {

        return Duration.ofSeconds(
                getLong(key, defaultValue)
        );
    }

    public static Duration getMinutes(
            String key,
            long defaultValue
    ) {

        return Duration.ofMinutes(
                getLong(key, defaultValue)
        );
    }

    public static Duration getDays(
            String key,
            long defaultValue
    ) {

        return Duration.ofDays(
                getLong(key, defaultValue)
        );
    }

    private static IllegalArgumentException invalidValue(
            String key,
            String value,
            String expectedType,
            Throwable cause
    ) {

        return new IllegalArgumentException(
                "Invalid configuration property: "
                        + key + "=" + value
                        + " (expected " + expectedType + ")",
                cause
        );
    }
}
