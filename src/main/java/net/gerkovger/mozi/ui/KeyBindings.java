
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.util.Configuration;

import javax.swing.KeyStroke;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

public record KeyBindings(
        List<KeyStroke> up,
        List<KeyStroke> down,
        List<KeyStroke> left,
        List<KeyStroke> right,
        List<KeyStroke> play
) {

    private static final String DEFAULT_UP =
            "UP,KP_UP,NUMPAD8";

    private static final String DEFAULT_DOWN =
            "DOWN,KP_DOWN,NUMPAD2";

    private static final String DEFAULT_LEFT =
            "LEFT,KP_LEFT,NUMPAD4";

    private static final String DEFAULT_RIGHT =
            "RIGHT,KP_RIGHT,NUMPAD6";

    private static final String DEFAULT_PLAY =
            "ENTER";

    public KeyBindings {

        up = List.copyOf(up);
        down = List.copyOf(down);
        left = List.copyOf(left);
        right = List.copyOf(right);
        play = List.copyOf(play);

        var registeredKeys = new HashSet<KeyStroke>();

        for (var keys : List.of(
                up, down, left, right, play
        )) {

            if (keys.isEmpty()) {

                throw new IllegalArgumentException(
                        "Every action must have at least one key"
                );
            }

            for (var key : keys) {

                if (!registeredKeys.add(key)) {

                    throw new IllegalArgumentException(
                            "Duplicate key binding: " + key
                    );
                }
            }
        }
    }

    public static KeyBindings defaults() {

        return new KeyBindings(
                parseKeys(DEFAULT_UP),
                parseKeys(DEFAULT_DOWN),
                parseKeys(DEFAULT_LEFT),
                parseKeys(DEFAULT_RIGHT),
                parseKeys(DEFAULT_PLAY)
        );
    }

    public static KeyBindings fromConfiguration() {

        return new KeyBindings(
                readKeys("mozi.key.up", DEFAULT_UP),
                readKeys("mozi.key.down", DEFAULT_DOWN),
                readKeys("mozi.key.left", DEFAULT_LEFT),
                readKeys("mozi.key.right", DEFAULT_RIGHT),
                readKeys("mozi.key.play", DEFAULT_PLAY)
        );
    }

    private static List<KeyStroke> readKeys(
            String property,
            String defaultValue
    ) {

        var value = Configuration.getString(
                property,
                defaultValue
        );

        try {

            return parseKeys(value);

        } catch (IllegalArgumentException e) {

            throw new IllegalArgumentException(
                    "Invalid key configuration: "
                            + property + "=" + value,
                    e
            );
        }
    }

    private static List<KeyStroke> parseKeys(
            String value
    ) {

        return Arrays.stream(value.split(","))
                .map(String::strip)
                .filter(key -> !key.isEmpty())
                .map(KeyBindings::parseKey)
                .distinct()
                .toList();
    }

    private static KeyStroke parseKey(String value) {

        var key = KeyStroke.getKeyStroke(value);

        if (key == null) {

            throw new IllegalArgumentException(
                    "Invalid key: " + value
            );
        }

        return key;
    }
}
