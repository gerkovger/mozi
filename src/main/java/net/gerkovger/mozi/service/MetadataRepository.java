
package net.gerkovger.mozi.service;

import java.sql.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class MetadataRepository {

    private static final String DATABASE_URL =
            "jdbc:sqlite:mozi.db";

    public MetadataRepository() throws SQLException {
        initialize();
    }

    private Connection connect() throws SQLException {

        var connection = DriverManager.getConnection(
                DATABASE_URL
        );

        try (var statement = connection.createStatement()) {

            statement.execute("PRAGMA busy_timeout = 5000");

        } catch (SQLException e) {

            connection.close();
            throw e;
        }

        return connection;
    }

    // --------------------------------------------------
    // Database initialization and migration
    // --------------------------------------------------

    private void initialize() throws SQLException {

        try (var connection = connect();
             var statement = connection.createStatement()) {

            statement.execute("PRAGMA journal_mode = WAL");

            connection.setAutoCommit(false);

            try {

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
                            hungarian_title TEXT
                        )
                        """);

                migrate(connection);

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

                connection.commit();

            } catch (SQLException | RuntimeException e) {

                connection.rollback();
                throw e;
            }
        }
    }

    private void migrate(Connection connection)
            throws SQLException {

        var existingColumns = new HashSet<String>();

        try (var statement = connection.createStatement();
             var rs = statement.executeQuery(
                     "PRAGMA table_info(movies)"
             )) {

            while (rs.next()) {
                existingColumns.add(rs.getString("name"));
            }
        }

        var columns = Map.ofEntries(
                Map.entry(
                        "file_size",
                        "INTEGER NOT NULL DEFAULT -1"
                ),
                Map.entry(
                        "last_modified",
                        "INTEGER NOT NULL DEFAULT 0"
                ),
                Map.entry(
                        "last_seen",
                        "INTEGER NOT NULL DEFAULT 0"
                ),
                Map.entry("imdb_id", "TEXT"),
                Map.entry("poster_url", "TEXT"),
                Map.entry("description", "TEXT"),
                Map.entry(
                        "watched",
                        "INTEGER NOT NULL DEFAULT 0"
                ),
                Map.entry("tmdb_id", "INTEGER"),
                Map.entry("poster_path", "TEXT"),
                Map.entry(
                        "tmdb_last_updated",
                        "INTEGER NOT NULL DEFAULT 0"
                ),
                Map.entry("hungarian_title", "TEXT")
        );

        try (var statement = connection.createStatement()) {

            for (var column : columns.entrySet()) {

                if (existingColumns.contains(
                        column.getKey()
                )) {
                    continue;
                }

                statement.execute(
                        "ALTER TABLE movies ADD COLUMN "
                                + column.getKey()
                                + " "
                                + column.getValue()
                );

                System.out.printf(
                        "[DB] Added column: %s%n",
                        column.getKey()
                );
            }
        }
    }

    // --------------------------------------------------
    // Refresh filesystem collection
    // --------------------------------------------------

    public void refreshCollection(
            List<Metadata> movies,
            long scanTime
    ) throws SQLException {

        if (scanTime <= 0) {
            throw new IllegalArgumentException(
                    "Invalid scan time"
            );
        }

        var sql = """
                INSERT INTO movies (
                    path,
                    title,
                    year,
                    running_time,
                    file_size,
                    last_modified,
                    last_seen
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(path) DO UPDATE SET
                    title = excluded.title,
                    year = excluded.year,
                    running_time = excluded.running_time,
                    file_size = excluded.file_size,
                    last_modified = excluded.last_modified,
                    last_seen = excluded.last_seen
                """;

        try (var connection = connect()) {

            connection.setAutoCommit(false);

            try {

                try (var statement =
                             connection.createStatement()) {

                    statement.executeUpdate(
                            "UPDATE movies SET last_seen = 0"
                    );
                }

                try (var statement =
                             connection.prepareStatement(sql)) {

                    for (var movie : movies) {

                        statement.setString(1, movie.path());
                        statement.setString(2, movie.title());

                        if (movie.year() == null) {
                            statement.setNull(3, Types.INTEGER);
                        } else {
                            statement.setInt(3, movie.year());
                        }

                        statement.setLong(
                                4, movie.runningTime()
                        );

                        statement.setLong(
                                5, movie.fileSize()
                        );

                        statement.setLong(
                                6, movie.lastModified()
                        );

                        statement.setLong(7, scanTime);

                        statement.addBatch();
                    }

                    statement.executeBatch();
                }

                int removed;

                try (var statement =
                             connection.createStatement()) {

                    removed = statement.executeUpdate("""
                            DELETE FROM movies
                            WHERE last_seen = 0
                            """);
                }

                connection.commit();

                System.out.printf(
                        "[DB] Removed movies: %d%n",
                        removed
                );

            } catch (SQLException | RuntimeException e) {

                connection.rollback();
                throw e;
            }
        }
    }

    // --------------------------------------------------
    // Result mapping
    // --------------------------------------------------

    private Metadata readMetadata(ResultSet rs)
            throws SQLException {

        int yearValue = rs.getInt("year");

        Integer year = rs.wasNull()
                ? null
                : yearValue;

        long tmdbValue = rs.getLong("tmdb_id");

        Long tmdbId = rs.wasNull()
                ? null
                : tmdbValue;

        return new Metadata(
                rs.getString("path"),
                rs.getString("title"),
                year,
                rs.getLong("running_time"),
                rs.getLong("file_size"),
                rs.getLong("last_modified"),
                rs.getLong("last_seen"),
                rs.getString("imdb_id"),
                rs.getString("poster_url"),
                rs.getString("description"),
                rs.getInt("watched") != 0,
                tmdbId,
                rs.getString("poster_path"),
                rs.getLong("tmdb_last_updated"),
                rs.getString("hungarian_title")
        );
    }

    private List<Metadata> query(
            String sql,
            Object... parameters
    ) throws SQLException {

        var result = new ArrayList<Metadata>();

        try (var connection = connect();
             var statement =
                     connection.prepareStatement(sql)) {

            for (int i = 0; i < parameters.length; i++) {

                statement.setObject(
                        i + 1,
                        parameters[i]
                );
            }

            try (var rs = statement.executeQuery()) {

                while (rs.next()) {
                    result.add(readMetadata(rs));
                }
            }
        }

        return result;
    }

    private void execute(
            String sql,
            Object... parameters
    ) throws SQLException {

        try (var connection = connect();
             var statement =
                     connection.prepareStatement(sql)) {

            for (int i = 0; i < parameters.length; i++) {

                statement.setObject(
                        i + 1,
                        parameters[i]
                );
            }

            statement.executeUpdate();
        }
    }

    // --------------------------------------------------
    // Queries
    // --------------------------------------------------

    public List<Metadata> findAll()
            throws SQLException {

        return query("""
                SELECT *
                FROM movies
                ORDER BY title COLLATE NOCASE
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

    public Optional<Metadata> findByPath(String path)
            throws SQLException {

        return query("""
                SELECT *
                FROM movies
                WHERE path = ?
                """, path)
                .stream()
                .findFirst();
    }

    public List<Metadata> findByTitle(String title)
            throws SQLException {

        var pattern = "%" + title + "%";

        return query("""
                SELECT *
                FROM movies
                WHERE title LIKE ?
                   OR hungarian_title LIKE ?
                ORDER BY title COLLATE NOCASE
                """, pattern, pattern);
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

    // --------------------------------------------------
    // Metadata updates
    // --------------------------------------------------

    public void updateTmdbMetadata(
            String path,
            TmdbService.TmdbMovie movie,
            String posterPath
    ) throws SQLException {

        execute("""
                UPDATE movies
                SET tmdb_id = ?,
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
                UPDATE movies
                SET imdb_id = ?,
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
                """, runningTime, path);
    }

    public void setWatched(
            String path,
            boolean watched
    ) throws SQLException {

        execute("""
                UPDATE movies
                SET watched = ?
                WHERE path = ?
                """, watched ? 1 : 0, path);
    }

    public void delete(String path)
            throws SQLException {

        execute("""
                DELETE FROM movies
                WHERE path = ?
                """, path);
    }

    public long count() throws SQLException {

        try (var connection = connect();
             var statement = connection.createStatement();
             var rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM movies"
             )) {

            return rs.next()
                    ? rs.getLong(1)
                    : 0;
        }
    }
}
