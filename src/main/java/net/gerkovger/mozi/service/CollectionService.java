
package net.gerkovger.mozi.service;

import net.gerkovger.mozi.data.MovieCollection;
import net.gerkovger.mozi.util.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public class CollectionService {

    private static final Pattern VALID_ID =
            Pattern.compile("[a-zA-Z0-9_-]+");

    private final Map<String, MovieCollection> collections;

    public CollectionService() {

        collections = loadCollections();
    }

    // --------------------------------------------------
    // Configuration loading
    // --------------------------------------------------

    private Map<String, MovieCollection> loadCollections() {

        var result =
                new LinkedHashMap<String, MovieCollection>();

        var configuredCollections = Configuration.getString(
                "mozi.collections",
                "movies"
        );

        for (var value : configuredCollections.split(",")) {

            var id = value.strip();

            if (id.isEmpty()) {
                continue;
            }

            validateId(id);

            if (result.containsKey(id)) {

                throw new IllegalArgumentException(
                        "Duplicate collection ID: " + id
                );
            }

            var collection = loadCollection(id);

            result.put(id, collection);

            System.out.printf(
                    "[COLLECTION] Loaded: %s (%s)%n",
                    collection.title(),
                    collection.root()
            );
        }

        if (result.isEmpty()) {

            throw new IllegalStateException(
                    "No collections configured"
            );
        }

        System.out.printf(
                "[COLLECTION] Total collections: %d%n",
                result.size()
        );

        return Collections.unmodifiableMap(result);
    }

    private MovieCollection loadCollection(String id) {

        var prefix = "mozi.collection." + id + ".";

        // Collection title

        var title = Configuration.getString(
                prefix + "title",
                id
        );

        if (title.isBlank()) {

            throw new IllegalArgumentException(
                    "Empty collection title: " + id
            );
        }

        // Collection root directory

        var rootValue = Configuration.getString(
                prefix + "root",
                null
        );

        if (rootValue == null || rootValue.isBlank()) {

            throw new IllegalArgumentException(
                    "Missing collection root: "
                            + prefix + "root"
            );
        }

        var root = Configuration.getPath(
                prefix + "root",
                rootValue
        );

        // Optional collection cover

        Path cover = null;

        var coverValue = Configuration.getString(
                prefix + "cover",
                null
        );

        if (coverValue != null && !coverValue.isBlank()) {

            cover = Configuration.getPath(
                    prefix + "cover",
                    coverValue
            );
        }

        // Minimum movie running time in minutes

        int minimumRunningTime = Configuration.getInt(
                prefix + "minimumRunningTime",
                0,
                0,
                Integer.MAX_VALUE
        );

        var collection = new MovieCollection(
                id,
                title,
                root,
                cover,
                Duration.ofMinutes(minimumRunningTime)
        );

        validateAvailability(collection);

        return collection;
    }

    // --------------------------------------------------
    // Validation
    // --------------------------------------------------

    private void validateId(String id) {

        if (!VALID_ID.matcher(id).matches()) {

            throw new IllegalArgumentException(
                    "Invalid collection ID: " + id
                            + " (allowed: letters, digits, "
                            + "underscores and hyphens)"
            );
        }
    }

    private void validateAvailability(
            MovieCollection collection
    ) {

        if (!isAvailable(collection)) {

            System.err.printf(
                    "[COLLECTION] Root unavailable: %s (%s)%n",
                    collection.title(),
                    collection.root()
            );
        }

        if (collection.cover() != null
                && !hasCover(collection)) {

            System.err.printf(
                    "[COLLECTION] Cover unavailable: %s (%s)%n",
                    collection.title(),
                    collection.cover()
            );
        }
    }

    // --------------------------------------------------
    // Collection access
    // --------------------------------------------------

    public List<MovieCollection> getCollections() {

        return List.copyOf(collections.values());
    }

    public Optional<MovieCollection> getCollection(String id) {

        return Optional.ofNullable(collections.get(id));
    }

    public MovieCollection requireCollection(String id) {

        return getCollection(id)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Unknown collection: " + id
                        )
                );
    }

    public MovieCollection getDefaultCollection() {

        return collections.values()
                .iterator()
                .next();
    }

    public List<String> getCollectionIds() {

        return List.copyOf(collections.keySet());
    }

    public boolean hasCollection(String id) {

        return collections.containsKey(id);
    }

    public int getCollectionCount() {

        return collections.size();
    }

    // --------------------------------------------------
    // Availability
    // --------------------------------------------------

    public boolean isAvailable(
            MovieCollection collection
    ) {

        return Files.isDirectory(collection.root())
                && Files.isReadable(collection.root());
    }

    public boolean hasCover(
            MovieCollection collection
    ) {

        return collection.cover() != null
                && Files.isRegularFile(collection.cover())
                && Files.isReadable(collection.cover());
    }

    public List<MovieCollection> getAvailableCollections() {

        return collections.values()
                .stream()
                .filter(this::isAvailable)
                .toList();
    }

    public List<MovieCollection> getUnavailableCollections() {

        return collections.values()
                .stream()
                .filter(collection -> !isAvailable(collection))
                .toList();
    }

    // --------------------------------------------------
    // Diagnostics
    // --------------------------------------------------

    public void printCollections() {

        System.out.println();
        System.out.println("========================================");
        System.out.println("CONFIGURED COLLECTIONS");
        System.out.println("========================================");

        for (var collection : collections.values()) {

            System.out.printf(
                    "%nID:           %s%n",
                    collection.id()
            );

            System.out.printf(
                    "Title:        %s%n",
                    collection.title()
            );

            System.out.printf(
                    "Root:         %s%n",
                    collection.root()
            );

            System.out.printf(
                    "Cover:        %s%n",
                    collection.cover() != null
                            ? collection.cover()
                            : "Not configured"
            );

            System.out.printf(
                    "Min. runtime: %d minutes%n",
                    collection.minimumRunningTime().toMinutes()
            );

            System.out.printf(
                    "Available:    %s%n",
                    isAvailable(collection) ? "Yes" : "No"
            );
        }

        System.out.println();
        System.out.println("========================================");
    }
}
