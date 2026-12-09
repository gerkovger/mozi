
package net.gerkovger.mozi.service;

import net.gerkovger.mozi.util.Configuration;

public record Metadata(
        String path,
        String title,
        Integer year,
        long runningTime,
        long fileSize,
        long lastModified,
        long lastSeen,
        String imdbId,
        String posterUrl,
        String description,
        boolean watched,
        Long tmdbId,
        String posterPath,
        long tmdbLastUpdated,
        String hungarianTitle,
        String localHungarianTitle,
        String localPosterPath
) {

    // Backward-compatible constructor

    public Metadata(
            String path,
            String title,
            Integer year,
            long runningTime,
            long fileSize,
            long lastModified,
            long lastSeen,
            String imdbId,
            String posterUrl,
            String description,
            boolean watched,
            Long tmdbId,
            String posterPath,
            long tmdbLastUpdated,
            String hungarianTitle
    ) {

        this(
                path,
                title,
                year,
                runningTime,
                fileSize,
                lastModified,
                lastSeen,
                imdbId,
                posterUrl,
                description,
                watched,
                tmdbId,
                posterPath,
                tmdbLastUpdated,
                hungarianTitle,
                null,
                null
        );
    }

    public String displayTitle() {

        var effectiveTitle = effectiveHungarianTitle();

        return effectiveTitle != null
                ? effectiveTitle
                : title;
    }

    public String effectiveHungarianTitle() {

        boolean localEnabled = Configuration.getBoolean(
                "mozi.local.metadata.enabled",
                true
        );

        boolean preferLocal = localEnabled
                && Configuration.getBoolean(
                        "mozi.local.metadata.prefer",
                        false
                );

        if (preferLocal && hasLocalHungarianTitle()) {

            return localHungarianTitle;
        }

        if (hasTmdbHungarianTitle()) {

            return hungarianTitle;
        }

        if (localEnabled && hasLocalHungarianTitle()) {

            return localHungarianTitle;
        }

        return null;
    }

    public boolean hasHungarianTitle() {

        return effectiveHungarianTitle() != null;
    }

    public boolean hasTmdbHungarianTitle() {

        return hungarianTitle != null
                && !hungarianTitle.isBlank();
    }

    public boolean hasLocalHungarianTitle() {

        return localHungarianTitle != null
                && !localHungarianTitle.isBlank();
    }

    public boolean hasLocalPoster() {

        return localPosterPath != null
                && !localPosterPath.isBlank();
    }

    public Metadata withLocalMetadata(
            String localHungarianTitle,
            String localPosterPath
    ) {

        return new Metadata(
                path,
                title,
                year,
                runningTime,
                fileSize,
                lastModified,
                lastSeen,
                imdbId,
                posterUrl,
                description,
                watched,
                tmdbId,
                posterPath,
                tmdbLastUpdated,
                hungarianTitle,
                localHungarianTitle,
                localPosterPath
        );
    }
}
