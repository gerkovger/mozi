
package net.gerkovger.mozi.data;

import net.gerkovger.mozi.service.TmdbService;
import net.gerkovger.mozi.util.Configuration;

import java.sql.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class MetadataRepository {

    private static final String DB_URL =
            "jdbc:sqlite:" + Configuration.getPath(
                    "mozi.database.path",
                    "mozi.db"
            );

    public MetadataRepository() throws SQLException {
        initializeDatabase();
    }

    // --------------------------------------------------
    // Database connection
    // --------------------------------------------------

    private Connection connect() throws SQLException {

        var connection = DriverManager.getConnection(DB_URL);

        try {

            try (var statement = connection.createStatement()) {

                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA foreign_keys = ON");
            }

            return connection;

        } catch (SQLException e) {

            connection.close();
            throw e;
        }
    }

    // --------------------------------------------------
    // Database initialization
    // --------------------------------------------------

    private void initializeDatabase() throws SQLException {

        try (var connection = connect()) {

            try (var statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode = WAL");
            }

            connection.setAutoCommit(false);

            try {

                createMoviesTable(connection);
                migrateMoviesTable(connection);
                createCollectionsTable(connection);
                createCollectionMoviesTable(connection);
                createIndexes(connection);

                connection.commit();

            } catch (SQLException | RuntimeException e) {

                connection.rollback();
                throw e;
            }
        }
    }

    private void createMoviesTable(
            Connection connection
    ) throws SQLException {

        try (var statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TABLE IF NOT EXISTS movies (
                        path TEXT PRIMARY KEY NOT NULL,
                        title TEXT NOT NULL,
                        year INTEGER,
                        running_time INTEGER NOT NULL DEFAULT -1,
                        file_size INTEGER NOT NULL DEFAULT -1,
                        last_modified INTEGER NOT NULL DEFAULT 0,
                        last_seen INTEGER NOT NULL DEFAULT 0,
                        imdb_id TEXT,
                        poster_url TEXT,
                        description TEXT,
                        watched INTEGER NOT NULL DEFAULT 0,
                        tmdb_id INTEGER,
                        poster_path TEXT,
                        tmdb_last_updated INTEGER NOT NULL DEFAULT 0,
                        hungarian_title TEXT,
                        local_hungarian_title TEXT,
                        local_poster_path TEXT
                    )
                    """);
        }
    }

    private void migrateMoviesTable(
            Connection connection
    ) throws SQLException {

        var existingColumns = new HashSet<String>();

        try (var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "PRAGMA table_info(movies)"
             )) {

            while (result.next()) {
                existingColumns.add(result.getString("name"));
            }
        }

        var requiredColumns =
                new LinkedHashMap<String, String>();

        requiredColumns.put("year", "INTEGER");

        requiredColumns.put(
                "running_time",
                "INTEGER NOT NULL DEFAULT -1"
        );

        requiredColumns.put(
                "file_size",
                "INTEGER NOT NULL DEFAULT -1"
        );

        requiredColumns.put(
                "last_modified",
                "INTEGER NOT NULL DEFAULT 0"
        );

        requiredColumns.put(
                "last_seen",
                "INTEGER NOT NULL DEFAULT 0"
        );

        requiredColumns.put("imdb_id", "TEXT");
        requiredColumns.put("poster_url", "TEXT");
        requiredColumns.put("description", "TEXT");

        requiredColumns.put(
                "watched",
                "INTEGER NOT NULL DEFAULT 0"
        );

        requiredColumns.put("tmdb_id", "INTEGER");
        requiredColumns.put("poster_path", "TEXT");

        requiredColumns.put(
                "tmdb_last_updated",
                "INTEGER NOT NULL DEFAULT 0"
        );

        requiredColumns.put("hungarian_title", "TEXT");

        // Local metadata migration

        requiredColumns.put("local_hungarian_title", "TEXT");
        requiredColumns.put("local_poster_path", "TEXT");

        try (var statement = connection.createStatement()) {

            for (var entry : requiredColumns.entrySet()) {

                if (existingColumns.contains(entry.getKey())) {
                    continue;
                }

                statement.execute(
                        "ALTER TABLE movies ADD COLUMN "
                                + entry.getKey()
                                + " "
                                + entry.getValue()
                );

                System.out.printf(
                        "[DB] Added column: %s%n",
                        entry.getKey()
                );
            }
        }
    }

    private void createCollectionsTable(
            Connection connection
    ) throws SQLException {

        try (var statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TABLE IF NOT EXISTS collections (
                        id TEXT PRIMARY KEY NOT NULL,
                        title TEXT NOT NULL,
                        root TEXT NOT NULL
                    )
                    """);
        }
    }

    private void createCollectionMoviesTable(
            Connection connection
    ) throws SQLException {

        try (var statement = connection.createStatement()) {

            statement.execute("""
                    CREATE TABLE IF NOT EXISTS collection_movies (
                        collection_id TEXT NOT NULL,
                        movie_path TEXT NOT NULL,
                        last_seen INTEGER NOT NULL DEFAULT 0,

                        PRIMARY KEY (collection_id, movie_path),

                        FOREIGN KEY (collection_id)
                            REFERENCES collections(id)
                            ON DELETE CASCADE,

                        FOREIGN KEY (movie_path)
                            REFERENCES movies(path)
                            ON DELETE CASCADE
                    )
                    """);
        }
    }

    private void createIndexes(
            Connection connection
    ) throws SQLException {

        try (var statement = connection.createStatement()) {

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_title
                    ON movies(title COLLATE NOCASE)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_year
                    ON movies(year)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_last_seen
                    ON movies(last_seen)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_imdb_id
                    ON movies(imdb_id)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_tmdb_id
                    ON movies(tmdb_id)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_hungarian_title
                    ON movies(hungarian_title COLLATE NOCASE)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_movies_local_hungarian_title
                    ON movies(local_hungarian_title COLLATE NOCASE)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_collection_movies_path
                    ON collection_movies(movie_path)
                    """);

            statement.execute("""
                    CREATE INDEX IF NOT EXISTS idx_collection_movies_seen
                    ON collection_movies(collection_id, last_seen)
                    """);
        }
    }

    // --------------------------------------------------
    // Collection registration
    // --------------------------------------------------

    public void registerCollection(
            MovieCollection collection
    ) throws SQLException {

        try (var connection = connect()) {
            registerCollection(connection, collection);
        }
    }

    private void registerCollection(
            Connection connection,
            MovieCollection collection
    ) throws SQLException {

        try (var statement = connection.prepareStatement("""
                INSERT INTO collections (
                    id,
                    title,
                    root
                )
                VALUES (?, ?, ?)

                ON CONFLICT(id) DO UPDATE SET
                    title = excluded.title,
                    root = excluded.root
                """)) {

            statement.setString(1, collection.id());
            statement.setString(2, collection.title());

            statement.setString(
                    3,
                    collection.root()
                            .toAbsolutePath()
                            .normalize()
                            .toString()
            );

            statement.executeUpdate();
        }
    }

    // --------------------------------------------------
    // Collection refresh
    // --------------------------------------------------

    public void refreshCollection(
            MovieCollection collection,
            List<Metadata> movies,
            long scanTime
    ) throws SQLException {

        Objects.requireNonNull(collection);
        Objects.requireNonNull(movies);

        if (scanTime <= 0) {
            throw new IllegalArgumentException("Invalid scan time");
        }

        int removed;

        try (var connection = connect()) {

            connection.setAutoCommit(false);

            try {

                registerCollection(connection, collection);

                resetCollectionLastSeen(
                        connection,
                        collection.id()
                );

                upsertMovies(
                        connection,
                        movies,
                        scanTime
                );

                upsertCollectionMemberships(
                        connection,
                        collection.id(),
                        movies,
                        scanTime
                );

                removed = removeUnseenMemberships(
                        connection,
                        collection.id()
                );

                if (Thread.currentThread().isInterrupted()) {
                    throw new SQLException(
                            "Collection refresh interrupted"
                    );
                }

                connection.commit();

            } catch (SQLException | RuntimeException e) {

                connection.rollback();
                throw e;
            }
        }

        System.out.printf(
                "[DB] Collection refreshed: %s, movies=%d, removed=%d%n",
                collection.title(),
                movies.size(),
                removed
        );
    }

    private void resetCollectionLastSeen(
            Connection connection,
            String collectionId
    ) throws SQLException {

        try (var statement = connection.prepareStatement("""
                UPDATE collection_movies
                SET last_seen = 0
                WHERE collection_id = ?
                """)) {

            statement.setString(1, collectionId);
            statement.executeUpdate();
        }
    }

    private void upsertMovies(
            Connection connection,
            List<Metadata> movies,
            long scanTime
    ) throws SQLException {

        try (var statement = connection.prepareStatement("""
                INSERT INTO movies (
                    path,
                    title,
                    year,
                    running_time,
                    file_size,
                    last_modified,
                    last_seen,
                    local_hungarian_title,
                    local_poster_path
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)

                ON CONFLICT(path) DO UPDATE SET
                    title = excluded.title,
                    year = excluded.year,
                    running_time = excluded.running_time,
                    file_size = excluded.file_size,
                    last_modified = excluded.last_modified,
                    last_seen = excluded.last_seen,
                    local_hungarian_title =
                        excluded.local_hungarian_title,
                    local_poster_path =
                        excluded.local_poster_path
                """)) {

            for (var movie : movies) {

                statement.setString(1, movie.path());
                statement.setString(2, movie.title());

                if (movie.year() != null) {
                    statement.setInt(3, movie.year());
                } else {
                    statement.setNull(3, Types.INTEGER);
                }

                statement.setLong(4, movie.runningTime());
                statement.setLong(5, movie.fileSize());
                statement.setLong(6, movie.lastModified());
                statement.setLong(7, scanTime);

                statement.setString(
                        8,
                        movie.localHungarianTitle()
                );

                statement.setString(
                        9,
                        movie.localPosterPath()
                );

                statement.addBatch();
            }

            statement.executeBatch();
        }
    }

    private void upsertCollectionMemberships(
            Connection connection,
            String collectionId,
            List<Metadata> movies,
            long scanTime
    ) throws SQLException {

        try (var statement = connection.prepareStatement("""
                INSERT INTO collection_movies (
                    collection_id,
                    movie_path,
                    last_seen
                )
                VALUES (?, ?, ?)

                ON CONFLICT(collection_id, movie_path)
                DO UPDATE SET
                    last_seen = excluded.last_seen
                """)) {

            for (var movie : movies) {

                statement.setString(1, collectionId);
                statement.setString(2, movie.path());
                statement.setLong(3, scanTime);

                statement.addBatch();
            }

            statement.executeBatch();
        }
    }

    private int removeUnseenMemberships(
            Connection connection,
            String collectionId
    ) throws SQLException {

        try (var statement = connection.prepareStatement("""
                DELETE FROM collection_movies
                WHERE collection_id = ?
                  AND last_seen = 0
                """)) {

            statement.setString(1, collectionId);

            return statement.executeUpdate();
        }
    }

    // --------------------------------------------------
    // Local metadata updates
    // --------------------------------------------------

    public void updateLocalMetadata(
            String path,
            String hungarianTitle,
            String posterPath
    ) throws SQLException {

        execute("""
                UPDATE movies SET
                    local_hungarian_title = ?,
                    local_poster_path = ?
                WHERE path = ?
                """,
                hungarianTitle,
                posterPath,
                path
        );
    }

    // --------------------------------------------------
    // Collection queries
    // --------------------------------------------------

    public List<Metadata> findByCollection(
            String collectionId
    ) throws SQLException {

        return query("""
                SELECT m.*
                FROM movies m

                INNER JOIN collection_movies cm
                    ON cm.movie_path = m.path

                WHERE cm.collection_id = ?

                ORDER BY m.title COLLATE NOCASE
                """,
                collectionId
        );
    }

    public Map<String, Metadata> findByCollectionAsMap(
            String collectionId
    ) throws SQLException {

        var result = new HashMap<String, Metadata>();

        for (var movie : findByCollection(collectionId)) {
            result.put(movie.path(), movie);
        }

        return result;
    }

    public long countByCollection(
            String collectionId
    ) throws SQLException {

        return queryCount("""
                SELECT COUNT(*)
                FROM collection_movies
                WHERE collection_id = ?
                """,
                collectionId
        );
    }

    public List<Metadata> findUnwatchedByCollection(
            String collectionId
    ) throws SQLException {

        return query("""
                SELECT m.*
                FROM movies m

                INNER JOIN collection_movies cm
                    ON cm.movie_path = m.path

                WHERE cm.collection_id = ?
                  AND m.watched = 0

                ORDER BY m.title COLLATE NOCASE
                """,
                collectionId
        );
    }

    public List<Metadata> findByTitle(
            String collectionId,
            String title
    ) throws SQLException {

        var pattern = "%" + title + "%";

        return query("""
                SELECT m.*
                FROM movies m

                INNER JOIN collection_movies cm
                    ON cm.movie_path = m.path

                WHERE cm.collection_id = ?
                  AND (
                      m.title LIKE ?
                      OR m.hungarian_title LIKE ?
                      OR m.local_hungarian_title LIKE ?
                  )

                ORDER BY m.title COLLATE NOCASE
                """,
                collectionId,
                pattern,
                pattern,
                pattern
        );
    }

    public void deleteCollection(
            String collectionId
    ) throws SQLException {

        execute("""
                DELETE FROM collections
                WHERE id = ?
                """,
                collectionId
        );
    }

    // --------------------------------------------------
    // Global movie queries
    // --------------------------------------------------

    public List<Metadata> findAll() throws SQLException {

        return query("""
                SELECT *
                FROM movies
                ORDER BY title COLLATE NOCASE
                """);
    }

    public List<Metadata> findAllCollectionMovies()
            throws SQLException {

        return query("""
                SELECT m.*
                FROM movies m

                WHERE EXISTS (
                    SELECT 1
                    FROM collection_movies cm
                    WHERE cm.movie_path = m.path
                )

                ORDER BY m.title COLLATE NOCASE
                """);
    }

    public Map<String, Metadata> findAllAsMap()
            throws SQLException {

        var result = new HashMap<String, Metadata>();

        for (var movie : findAll()) {
            result.put(movie.path(), movie);
        }

        return result;
    }

    public Optional<Metadata> findByPath(
            String path
    ) throws SQLException {

        return query("""
                SELECT *
                FROM movies
                WHERE path = ?
                """,
                path
        ).stream().findFirst();
    }

    public List<Metadata> findByTitle(
            String title
    ) throws SQLException {

        var pattern = "%" + title + "%";

        return query("""
                SELECT *
                FROM movies

                WHERE title LIKE ?
                   OR hungarian_title LIKE ?
                   OR local_hungarian_title LIKE ?

                ORDER BY title COLLATE NOCASE
                """,
                pattern,
                pattern,
                pattern
        );
    }

    public List<Metadata> findUnwatched()
            throws SQLException {

        return query("""
                SELECT *
                FROM movies
                WHERE watched = 0
                ORDER BY title COLLATE NOCASE
                """);
    }

    public List<Metadata> findWithoutTmdbMetadata()
            throws SQLException {

        return query("""
                SELECT *
                FROM movies
                WHERE tmdb_id IS NULL
                ORDER BY title COLLATE NOCASE
                """);
    }

    public List<Metadata> findWithTmdbMetadata()
            throws SQLException {

        return query("""
                SELECT *
                FROM movies
                WHERE tmdb_id IS NOT NULL
                ORDER BY title COLLATE NOCASE
                """);
    }

    public long count() throws SQLException {

        return queryCount("""
                SELECT COUNT(*)
                FROM movies
                """);
    }

    // --------------------------------------------------
    // Orphaned movies
    // --------------------------------------------------

    public List<Metadata> findOrphanedMovies()
            throws SQLException {

        return query("""
                SELECT m.*
                FROM movies m

                WHERE NOT EXISTS (
                    SELECT 1
                    FROM collection_movies cm
                    WHERE cm.movie_path = m.path
                )

                ORDER BY m.title COLLATE NOCASE
                """);
    }

    public int deleteOrphanedMovies()
            throws SQLException {

        return execute("""
                DELETE FROM movies

                WHERE NOT EXISTS (
                    SELECT 1
                    FROM collection_movies cm
                    WHERE cm.movie_path = movies.path
                )
                """);
    }

    // --------------------------------------------------
    // TMDB metadata updates
    // --------------------------------------------------

    public void updateTmdbMetadata(
            String path,
            TmdbService.TmdbMovie movie,
            String posterPath
    ) throws SQLException {

        execute("""
                UPDATE movies SET
                    tmdb_id = ?,
                    imdb_id = ?,
                    poster_url = ?,
                    poster_path = ?,
                    description = ?,
                    tmdb_last_updated = ?,
                    hungarian_title = ?

                WHERE path = ?
                """,
                movie.tmdbId(),
                movie.imdbId(),
                movie.posterUrl(),
                posterPath,
                movie.description(),
                System.currentTimeMillis(),
                movie.hungarianTitle(),
                path
        );
    }

    public void updateExternalMetadata(
            String path,
            String imdbId,
            String posterUrl,
            String description
    ) throws SQLException {

        execute("""
                UPDATE movies SET
                    imdb_id = ?,
                    poster_url = ?,
                    description = ?

                WHERE path = ?
                """,
                imdbId,
                posterUrl,
                description,
                path
        );
    }

    public void updateRunningTime(
            String path,
            long runningTime
    ) throws SQLException {

        execute("""
                UPDATE movies
                SET running_time = ?
                WHERE path = ?
                """,
                runningTime,
                path
        );
    }

    public void setWatched(
            String path,
            boolean watched
    ) throws SQLException {

        execute("""
                UPDATE movies
                SET watched = ?
                WHERE path = ?
                """,
                watched ? 1 : 0,
                path
        );
    }

    public void delete(String path)
            throws SQLException {

        execute("""
                DELETE FROM movies
                WHERE path = ?
                """,
                path
        );
    }

    // --------------------------------------------------
    // Result mapping
    // --------------------------------------------------

    private Metadata readMetadata(
            ResultSet result
    ) throws SQLException {

        int yearValue = result.getInt("year");

        Integer year = result.wasNull()
                ? null
                : yearValue;

        long tmdbIdValue = result.getLong("tmdb_id");

        Long tmdbId = result.wasNull()
                ? null
                : tmdbIdValue;

        return new Metadata(
                result.getString("path"),
                result.getString("title"),
                year,
                result.getLong("running_time"),
                result.getLong("file_size"),
                result.getLong("last_modified"),
                result.getLong("last_seen"),
                result.getString("imdb_id"),
                result.getString("poster_url"),
                result.getString("description"),
                result.getInt("watched") != 0,
                tmdbId,
                result.getString("poster_path"),
                result.getLong("tmdb_last_updated"),
                result.getString("hungarian_title"),
                result.getString("local_hungarian_title"),
                result.getString("local_poster_path")
        );
    }

    // --------------------------------------------------
    // SQL utilities
    // --------------------------------------------------

    private List<Metadata> query(
            String sql,
            Object... parameters
    ) throws SQLException {

        var movies = new ArrayList<Metadata>();

        try (var connection = connect();
             var statement = connection.prepareStatement(sql)) {

            bindParameters(statement, parameters);

            try (var result = statement.executeQuery()) {

                while (result.next()) {
                    movies.add(readMetadata(result));
                }
            }
        }

        return movies;
    }

    private long queryCount(
            String sql,
            Object... parameters
    ) throws SQLException {

        try (var connection = connect();
             var statement = connection.prepareStatement(sql)) {

            bindParameters(statement, parameters);

            try (var result = statement.executeQuery()) {

                return result.next()
                        ? result.getLong(1)
                        : 0;
            }
        }
    }

    private int execute(
            String sql,
            Object... parameters
    ) throws SQLException {

        try (var connection = connect();
             var statement = connection.prepareStatement(sql)) {

            bindParameters(statement, parameters);

            return statement.executeUpdate();
        }
    }

    private void bindParameters(
            PreparedStatement statement,
            Object... parameters
    ) throws SQLException {

        for (int i = 0; i < parameters.length; i++) {
            statement.setObject(i + 1, parameters[i]);
        }
    }
}
