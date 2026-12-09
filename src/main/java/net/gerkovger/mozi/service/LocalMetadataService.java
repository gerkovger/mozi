
package net.gerkovger.mozi.service;

import net.gerkovger.mozi.data.Metadata;
import net.gerkovger.mozi.util.Configuration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

public class LocalMetadataService {

    private static final String INFO_FILENAME =
            "movie.info";

    private static final List<String> POSTER_FILENAMES =
            List.of(
                    "poster.jpg",
                    "poster.png",
                    "poster.jpeg"
            );

    // --------------------------------------------------
    // Configuration
    // --------------------------------------------------

    public boolean isEnabled() {

        return Configuration.getBoolean(
                "mozi.local.metadata.enabled",
                true
        );
    }

    public boolean isPreferred() {

        return isEnabled()
                && Configuration.getBoolean(
                        "mozi.local.metadata.prefer",
                        false
                );
    }

    // --------------------------------------------------
    // Local metadata
    // --------------------------------------------------

    public LocalMetadata getMetadata(
            Metadata movie
    ) throws IOException {

        return getMetadata(
                Path.of(movie.path())
        );
    }

    public LocalMetadata getMetadata(
            Path movieFile
    ) throws IOException {

        if (!isEnabled()) {

            return LocalMetadata.empty();
        }

        var directory = getMovieDirectory(movieFile);

        if (directory == null) {

            return LocalMetadata.empty();
        }

        var properties = loadProperties(directory);

        var hungarianTitle = readProperty(
                properties,
                "title.hu"
        );

        var posterPath = findPoster(directory)
                .orElse(null);

        return new LocalMetadata(
                hungarianTitle,
                posterPath
        );
    }

    // --------------------------------------------------
    // Hungarian title
    // --------------------------------------------------

    public Optional<String> getHungarianTitle(
            Metadata movie
    ) throws IOException {

        return getHungarianTitle(
                Path.of(movie.path())
        );
    }

    public Optional<String> getHungarianTitle(
            Path movieFile
    ) throws IOException {

        if (!isEnabled()) {

            return Optional.empty();
        }

        var directory = getMovieDirectory(movieFile);

        if (directory == null) {

            return Optional.empty();
        }

        var properties = loadProperties(directory);

        return Optional.ofNullable(
                readProperty(
                        properties,
                        "title.hu"
                )
        );
    }

    // --------------------------------------------------
    // Poster discovery
    // --------------------------------------------------

    public Optional<Path> getPosterPath(
            Metadata movie
    ) {

        return getPosterPath(
                Path.of(movie.path())
        );
    }

    public Optional<Path> getPosterPath(
            Path movieFile
    ) {

        if (!isEnabled()) {

            return Optional.empty();
        }

        var directory = getMovieDirectory(movieFile);

        if (directory == null) {

            return Optional.empty();
        }

        return findPoster(directory);
    }

    public boolean hasPoster(Metadata movie) {

        return getPosterPath(movie).isPresent();
    }

    private Optional<Path> findPoster(
            Path directory
    ) {

        for (var filename : POSTER_FILENAMES) {

            var path = directory.resolve(filename);

            if (Files.isRegularFile(path)
                    && Files.isReadable(path)) {

                return Optional.of(path);
            }
        }

        return Optional.empty();
    }

    // --------------------------------------------------
    // Poster loading
    // --------------------------------------------------

    public Optional<BufferedImage> loadPoster(
            Metadata movie
    ) {

        return loadPoster(
                Path.of(movie.path())
        );
    }

    public Optional<BufferedImage> loadPoster(
            Path movieFile
    ) {

        if (!isEnabled()) {

            return Optional.empty();
        }

        var directory = getMovieDirectory(movieFile);

        if (directory == null) {

            return Optional.empty();
        }

        for (var filename : POSTER_FILENAMES) {

            var path = directory.resolve(filename);

            if (!Files.isRegularFile(path)
                    || !Files.isReadable(path)) {

                continue;
            }

            try {

                var image = ImageIO.read(
                        path.toFile()
                );

                if (image != null) {

                    return Optional.of(image);
                }

                System.err.printf(
                        "[LOCAL] Invalid poster image: %s%n",
                        path
                );

            } catch (IOException e) {

                System.err.printf(
                        "[LOCAL] Cannot read poster: %s: %s%n",
                        path,
                        e.getMessage()
                );
            }
        }

        return Optional.empty();
    }

    // --------------------------------------------------
    // Properties loading
    // --------------------------------------------------

    private Properties loadProperties(
            Path directory
    ) throws IOException {

        var properties = new Properties();

        var infoFile = directory.resolve(
                INFO_FILENAME
        );

        if (Files.notExists(infoFile)) {

            return properties;
        }

        if (!Files.isRegularFile(infoFile)
                || !Files.isReadable(infoFile)) {

            throw new IOException(
                    "Cannot read local metadata: "
                            + infoFile
            );
        }

        try (var reader = Files.newBufferedReader(
                infoFile,
                StandardCharsets.UTF_8
        )) {

            properties.load(reader);

        } catch (IllegalArgumentException e) {

            throw new IOException(
                    "Invalid local metadata: " + infoFile,
                    e
            );
        }

        return properties;
    }

    private String readProperty(
            Properties properties,
            String key
    ) {

        var value = properties.getProperty(key);

        if (value == null) {

            return null;
        }

        value = value.strip();

        // Java Properties does not remove quotes.
        // Support both quoted and unquoted values.

        if (value.length() >= 2) {

            boolean doubleQuoted =
                    value.startsWith("\"")
                            && value.endsWith("\"");

            boolean singleQuoted =
                    value.startsWith("'")
                            && value.endsWith("'");

            if (doubleQuoted || singleQuoted) {

                value = value.substring(
                        1,
                        value.length() - 1
                ).strip();
            }
        }

        return value.isBlank()
                ? null
                : value;
    }

    // --------------------------------------------------
    // Filesystem utilities
    // --------------------------------------------------

    private Path getMovieDirectory(
            Path movieFile
    ) {

        return movieFile
                .toAbsolutePath()
                .normalize()
                .getParent();
    }

    // --------------------------------------------------
    // Local metadata record
    // --------------------------------------------------

    public record LocalMetadata(
            String hungarianTitle,
            Path posterPath
    ) {

        public static LocalMetadata empty() {

            return new LocalMetadata(
                    null,
                    null
            );
        }

        public boolean hasHungarianTitle() {

            return hungarianTitle != null
                    && !hungarianTitle.isBlank();
        }

        public boolean hasPoster() {

            return posterPath != null;
        }

        public boolean isEmpty() {

            return !hasHungarianTitle()
                    && !hasPoster();
        }
    }
}
