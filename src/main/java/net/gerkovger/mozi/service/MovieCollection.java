package net.gerkovger.mozi.service;

import java.nio.file.Path;
import java.time.Duration;

public record MovieCollection(
        String id,
        String title,
        Path root,
        Path cover,
        Duration minimumRunningTime
) {
}