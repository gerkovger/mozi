
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.util.Configuration;

import javax.swing.KeyStroke;
import java.util.HashSet;
import java.util.List;

public record KeyBindings(
        KeyStroke up,
        KeyStroke down,
        KeyStroke left,
        KeyStroke right,
        KeyStroke play
) {

    public KeyBindings {

        var keys = List.of(up, down, left, right, play);

        if (new HashSet<>(keys).size() != keys.size()) {

            throw new IllegalArgumentException(
                    "Key bindings must be unique"
            );
        }
    }

    public static KeyBindings defaults() {

        return new KeyBindings(
                KeyStroke.getKeyStroke("UP"),
                KeyStroke.getKeyStroke("DOWN"),
                KeyStroke.getKeyStroke("LEFT"),
                KeyStroke.getKeyStroke("RIGHT"),
                KeyStroke.getKeyStroke("ENTER")
        );
    }

    public static KeyBindings fromConfiguration() {

        return new KeyBindings(
                Configuration.getKeyStroke(
                        "mozi.key.up", "UP"
                ),
                Configuration.getKeyStroke(
                        "mozi.key.down", "DOWN"
                ),
                Configuration.getKeyStroke(
                        "mozi.key.left", "LEFT"
                ),
                Configuration.getKeyStroke(
                        "mozi.key.right", "RIGHT"
                ),
                Configuration.getKeyStroke(
                        "mozi.key.play", "ENTER"
                )
        );
    }
}
