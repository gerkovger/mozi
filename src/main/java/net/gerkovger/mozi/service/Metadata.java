
package net.gerkovger.mozi.service;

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
        String hungarianTitle
) {

    public String displayTitle() {

        return hungarianTitle != null
                && !hungarianTitle.isBlank()
                ? hungarianTitle
                : title;
    }
}
