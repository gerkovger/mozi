
package net.gerkovger.mozi.service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class MetaService {

    private static final Set<String> MOVIE_EXTENSIONS =
            Set.of("avi", "mp4", "mkv", "iso");

    private static final Path COLLECTION_ROOT =
            Path.of("/home/gerger/nasi/puding");

    private static final Pattern RELEASE_TAGS = Pattern.compile(
            "(?i)[.\\s_-]+(480p|720p|1080[pi]|2160p|4k|"
                    + "BluRay|BDRip|BRRip|WEB[-.]?DL|WEBRip|"
                    + "HDTV|REMUX|x264|x265|HEVC|AVC)\\b.*"
    );

    private static final Pattern YEAR = Pattern.compile(
            "\\s*[\\[(]?((?:19|20)\\d{2})[\\])]?\\s*$"
    );

    private static final Pattern SAMPLE = Pattern.compile(
            "(?i)(?:^|[.\\s_-])sample(?:$|[.\\s_-])"
    );

    private static final Duration TMDB_METADATA_LIFETIME =
            Duration.ofDays(30);

    private final MetadataRepository repository;

    private final ScreenshotService screenshotService =
            new ScreenshotService();

    private TmdbService tmdbService;

    public MetaService() throws SQLException {

        repository = new MetadataRepository();
    }

    private synchronized TmdbService getTmdbService()
            throws IOException {

        if (tmdbService == null) {
            tmdbService = new TmdbService();
        }

        return tmdbService;
    }

    // --------------------------------------------------
    // Collection refresh
    // --------------------------------------------------

    public void refreshCollection()
            throws IOException, SQLException {

        refreshCollection(Duration.ZERO);
    }

    public synchronized void refreshCollection(
            Duration minimumRunningTime
    ) throws IOException, SQLException {

        Objects.requireNonNull(minimumRunningTime);

        if (minimumRunningTime.isNegative()) {

            throw new IllegalArgumentException(
                    "Minimum running time cannot be negative"
            );
        }

        if (!Files.isDirectory(COLLECTION_ROOT)) {

            throw new IOException(
                    "Collection root is unavailable: "
                            + COLLECTION_ROOT
            );
        }

        long scanTime = System.currentTimeMillis();

        var existingMovies = repository.findAllAsMap();
        var movies = new ArrayList<Metadata>();

        int added = 0;
        int updated = 0;
        int unchanged = 0;
        int excluded = 0;

        try (var paths = Files.find(
                COLLECTION_ROOT,
                Integer.MAX_VALUE,
                this::isMovieFile
        )) {

            var iterator = paths.iterator();

            while (iterator.hasNext()) {

                checkInterrupted();

                var file = iterator.next();

                var path = file.toAbsolutePath()
                        .normalize()
                        .toString();

                var attrs = Files.readAttributes(
                        file,
                        BasicFileAttributes.class
                );

                var existing = existingMovies.get(path);

                boolean reusable = existing != null
                        && !hasChanged(existing, attrs)
                        && existing.runningTime() >= 0;

                Metadata metadata;

                if (reusable) {

                    metadata = markAsSeen(
                            existing,
                            scanTime
                    );

                } else {

                    metadata = getMetadata(
                            file,
                            attrs,
                            scanTime,
                            existing
                    );
                }

                checkInterrupted();

                if (!matchesMinimumRunningTime(
                        metadata,
                        minimumRunningTime
                )) {

                    excluded++;
                    continue;
                }

                movies.add(metadata);

                if (existing == null) {
                    added++;
                } else if (reusable) {
                    unchanged++;
                } else {
                    updated++;
                }
            }

        } catch (UncheckedIOException e) {

            throw e.getCause();
        }

        checkInterrupted();

        repository.refreshCollection(movies, scanTime);

        System.out.printf(
                """
                
                COLLECTION REFRESH SUMMARY
                Added:      %d
                Updated:    %d
                Unchanged:  %d
                Excluded:   %d
                Total:      %d
                Min length: %s
                %n""",
                added,
                updated,
                unchanged,
                excluded,
                movies.size(),
                minimumRunningTime
        );
    }

    private void checkInterrupted() throws IOException {

        if (Thread.currentThread().isInterrupted()) {

            throw new IOException(
                    "Collection scan interrupted"
            );
        }
    }

    private boolean matchesMinimumRunningTime(
            Metadata metadata,
            Duration minimumRunningTime
    ) {

        if (minimumRunningTime.isZero()) {
            return true;
        }

        if (metadata.runningTime() < 0) {
            return false;
        }

        return Duration.ofSeconds(metadata.runningTime())
                .compareTo(minimumRunningTime) >= 0;
    }

    private boolean isMovieFile(
            Path file,
            BasicFileAttributes attrs
    ) {

        if (!attrs.isRegularFile()) {
            return false;
        }

        var name = file.getFileName()
                .toString()
                .toLowerCase(Locale.ROOT);

        int dot = name.lastIndexOf('.');

        if (dot < 0) {
            return false;
        }

        var extension = name.substring(dot + 1);

        return MOVIE_EXTENSIONS.contains(extension)
                && !SAMPLE.matcher(name).find();
    }

    private boolean hasChanged(
            Metadata existing,
            BasicFileAttributes attrs
    ) {

        return existing.fileSize() != attrs.size()
                || existing.lastModified()
                != attrs.lastModifiedTime().toMillis();
    }

    private Metadata markAsSeen(
            Metadata movie,
            long scanTime
    ) {

        return new Metadata(
                movie.path(),
                movie.title(),
                movie.year(),
                movie.runningTime(),
                movie.fileSize(),
                movie.lastModified(),
                scanTime,
                movie.imdbId(),
                movie.posterUrl(),
                movie.description(),
                movie.watched(),
                movie.tmdbId(),
                movie.posterPath(),
                movie.tmdbLastUpdated(),
                movie.hungarianTitle()
        );
    }

    private Metadata getMetadata(
            Path file,
            BasicFileAttributes attrs,
            long scanTime,
            Metadata existing
    ) {

        var name = file.getFileName().toString();

        name = name.replaceFirst(
                "(?i)\\.(mkv|mp4|avi)$",
                ""
        );

        name = RELEASE_TAGS.matcher(name)
                .replaceFirst("");

        name = name.replaceAll("[._]", " ").strip();
        name = name.replaceAll("\\s+", " ");

        var matcher = YEAR.matcher(name);

        Integer year = null;

        if (matcher.find() && matcher.start() > 0) {

            year = Integer.parseInt(matcher.group(1));

            name = name.substring(
                    0,
                    matcher.start()
            ).strip();
        }

        long runningTime = getRunningTime(file);

        if (runningTime < 0
                && existing != null
                && !hasChanged(existing, attrs)) {

            runningTime = existing.runningTime();
        }

        return new Metadata(
                file.toAbsolutePath().normalize().toString(),
                name,
                year,
                runningTime,
                attrs.size(),
                attrs.lastModifiedTime().toMillis(),
                scanTime,
                existing != null ? existing.imdbId() : null,
                existing != null ? existing.posterUrl() : null,
                existing != null ? existing.description() : null,
                existing != null && existing.watched(),
                existing != null ? existing.tmdbId() : null,
                existing != null ? existing.posterPath() : null,
                existing != null ? existing.tmdbLastUpdated() : 0,
                existing != null ? existing.hungarianTitle() : null
        );
    }

    // --------------------------------------------------
    // FFprobe
    // --------------------------------------------------

    private long getRunningTime(Path file) {

        Process process = null;

        try {

            process = new ProcessBuilder(
                    "ffprobe",
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of", "default=noprint_wrappers=1:nokey=1",
                    file.toAbsolutePath().toString()
            )
                    .redirectError(
                            ProcessBuilder.Redirect.DISCARD
                    )
                    .start();

            if (!process.waitFor(15, TimeUnit.SECONDS)) {

                System.err.println(
                        "ffprobe timeout: " + file
                );

                return -1;
            }

            if (process.exitValue() != 0) {
                return -1;
            }

            try (var reader = process.inputReader()) {

                var line = reader.readLine();

                if (line == null) {
                    return -1;
                }

                double duration =
                        Double.parseDouble(line.strip());

                return Double.isFinite(duration)
                        && duration >= 0
                        ? Math.round(duration)
                        : -1;
            }

        } catch (IOException | NumberFormatException e) {

            System.err.println(
                    "Cannot determine running time: " + file
            );

            return -1;

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            return -1;

        } finally {

            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    // --------------------------------------------------
    // TMDB metadata refresh
    // --------------------------------------------------

    public void refreshExternalMetadata()
            throws IOException, SQLException,
            InterruptedException {

        refreshExternalMetadata(false);
    }

    public synchronized void refreshExternalMetadata(
            boolean force
    ) throws IOException, SQLException,
            InterruptedException {

        var movies = repository.findAll();

        var notFoundMovies = new ArrayList<Metadata>();
        var withoutPosterMovies = new ArrayList<Metadata>();
        var withoutHungarianTitle = new ArrayList<Metadata>();
        var failedMovies = new ArrayList<Metadata>();

        int updated = 0;
        int skipped = 0;

        TmdbService tmdb;

        try {

            tmdb = getTmdbService();

        } catch (IOException | IllegalStateException e) {

            System.err.printf(
                    "[TMDB] Service unavailable: %s%n",
                    e.getMessage()
            );

            generateMissingPosters();

            return;
        }

        for (var movie : movies) {

            if (Thread.currentThread().isInterrupted()) {

                throw new InterruptedException(
                        "TMDB refresh interrupted"
                );
            }

            try {

                if (!force && !needsTmdbRefresh(movie)) {

                    skipped++;

                    if (movie.hungarianTitle() == null
                            || movie.hungarianTitle().isBlank()) {

                        withoutHungarianTitle.add(movie);
                    }

                    continue;
                }

                var result = resolveTmdbMovie(tmdb, movie);

                if (result.isEmpty()) {

                    notFoundMovies.add(movie);

                    System.out.printf(
                            "[TMDB] No match: %s (%s)%n",
                            movie.title(),
                            movie.year()
                    );

                    continue;
                }

                var tmdbMovie = result.get();

                saveTmdbMetadata(movie, tmdbMovie);

                updated++;

                System.out.printf(
                        "[TMDB] %s -> %s (%d)%n",
                        movie.title(),
                        tmdbMovie.displayTitle(),
                        tmdbMovie.tmdbId()
                );

            } catch (IOException e) {

                failedMovies.add(movie);

                System.err.printf(
                        "[TMDB] Failed: %s: %s%n",
                        movie.title(),
                        e.getMessage()
                );
            }
        }

        // Re-read the database after metadata updates.
        // This avoids inspecting stale Metadata records.

        withoutHungarianTitle.clear();

        for (var movie : repository.findAll()) {

            if (getTmdbPosterPath(movie).isEmpty()) {

                withoutPosterMovies.add(movie);
            }

            if (movie.hungarianTitle() == null
                    || movie.hungarianTitle().isBlank()) {

                withoutHungarianTitle.add(movie);
            }
        }

        System.out.printf(
                """
                
                ========================================
                TMDB REFRESH SUMMARY
                ========================================
                Total movies:            %d
                Updated:                 %d
                Skipped:                 %d
                Not found:               %d
                Without TMDB poster:     %d
                Without Hungarian title: %d
                Failed requests:         %d
                %n""",
                movies.size(),
                updated,
                skipped,
                notFoundMovies.size(),
                withoutPosterMovies.size(),
                withoutHungarianTitle.size(),
                failedMovies.size()
        );

        printMovieList(
                "MOVIES NOT FOUND",
                notFoundMovies
        );

        printMovieList(
                "MOVIES WITHOUT TMDB POSTERS",
                withoutPosterMovies
        );

        printMovieList(
                "MOVIES WITHOUT HUNGARIAN TITLES",
                withoutHungarianTitle
        );

        printMovieList(
                "FAILED REQUESTS",
                failedMovies
        );

        // Final fallback, including movies for which
        // TMDB requests or poster downloads failed.

        generateMissingPosters();
    }

    private Optional<TmdbService.TmdbMovie> resolveTmdbMovie(
            TmdbService tmdb,
            Metadata movie
    ) throws IOException, InterruptedException {

        if (movie.tmdbId() == null) {

            return tmdb.findMovie(
                    movie.title(),
                    movie.year()
            );
        }

        var existing = tmdb.getMovie(movie.tmdbId());

        if (TmdbService.hasPoster(existing)) {
            return Optional.of(existing);
        }

        System.out.printf(
                "[TMDB] Existing movie has no poster: %s%n",
                movie.title()
        );

        var result = tmdb.findMovie(
                movie.title(),
                movie.year()
        );

        if (result.isPresent()
                && TmdbService.hasPoster(result.get())) {

            var candidate = result.get();

            if (candidate.tmdbId() == existing.tmdbId()) {
                return result;
            }

            System.out.printf(
                    "[TMDB] Alternative match found: "
                            + "%s (%d), existing ID=%d. "
                            + "Manual assignment required.%n",
                    candidate.title(),
                    candidate.tmdbId(),
                    existing.tmdbId()
            );
        }

        return Optional.of(existing);
    }

    private boolean needsTmdbRefresh(
            Metadata movie
    ) throws IOException {

        if (movie.tmdbId() == null) {
            return true;
        }

        long age = System.currentTimeMillis()
                - movie.tmdbLastUpdated();

        if (age >= TMDB_METADATA_LIFETIME.toMillis()) {
            return true;
        }

        if (movie.posterUrl() == null
                || movie.posterUrl().isBlank()) {

            return true;
        }

        var poster = getTmdbPosterPath(movie);

        return poster.isEmpty()
                || !TmdbService.isCacheValid(poster.get());
    }

    private void saveTmdbMetadata(
            Metadata existing,
            TmdbService.TmdbMovie movie
    ) throws IOException, SQLException,
            InterruptedException {

        String posterPath = null;

        boolean sameMovie = Objects.equals(
                existing.tmdbId(),
                movie.tmdbId()
        );

        IOException downloadError = null;

        if (TmdbService.hasPoster(movie)) {

            try {

                posterPath = getTmdbService()
                        .cachePoster(movie)
                        .map(path -> path.toAbsolutePath().toString())
                        .orElse(null);

            } catch (IOException e) {

                downloadError = e;

                System.err.printf(
                        "[TMDB] Poster download failed: %s: %s%n",
                        movie.displayTitle(),
                        e.getMessage()
                );
            }
        }

        // Preserve an existing TMDB poster if possible.
        // Never store a generated screenshot as a TMDB poster.

        if (posterPath == null && sameMovie) {

            posterPath = getTmdbPosterPath(existing)
                    .map(path -> path.toAbsolutePath().toString())
                    .orElse(null);
        }

        String hungarianTitle = movie.hungarianTitle();

        if ((hungarianTitle == null
                || hungarianTitle.isBlank())
                && sameMovie) {

            hungarianTitle = existing.hungarianTitle();
        }

        String posterUrl = movie.posterUrl();

        if (!TmdbService.hasPoster(movie)
                && sameMovie
                && posterPath != null) {

            posterUrl = existing.posterUrl();
        }

        // Ensure a failed download is retried on a later refresh.

        if (downloadError != null) {

            posterUrl = null;
        }

        var metadata = new TmdbService.TmdbMovie(
                movie.tmdbId(),
                movie.title(),
                movie.imdbId(),
                posterUrl,
                movie.description(),
                hungarianTitle
        );

        // Save metadata even when the poster download fails.

        repository.updateTmdbMetadata(
                existing.path(),
                metadata,
                posterPath
        );
    }

    public synchronized void assignTmdbMovie(
            String path,
            long tmdbId
    ) throws IOException, SQLException,
            InterruptedException {

        var existing = repository.findByPath(path)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Movie not found: " + path
                        )
                );

        var movie = getTmdbService().getMovie(tmdbId);

        saveTmdbMetadata(existing, movie);

        var updated = repository.findByPath(path)
                .orElseThrow();

        if (getPosterPath(updated).isEmpty()) {

            screenshotService.generatePoster(updated);
        }
    }

    // --------------------------------------------------
    // Generated fallback posters
    // --------------------------------------------------

    public synchronized void generateMissingPosters()
            throws SQLException, InterruptedException {

        var movies = repository.findAll();

        var failedMovies = new ArrayList<Metadata>();

        int generated = 0;
        int cached = 0;
        int withTmdbPoster = 0;

        for (var movie : movies) {

            if (Thread.currentThread().isInterrupted()) {

                throw new InterruptedException(
                        "Screenshot generation interrupted"
                );
            }

            if (getTmdbPosterPath(movie).isPresent()) {

                withTmdbPoster++;
                continue;
            }

            if (screenshotService.getCachedPoster(movie)
                    .isPresent()) {

                cached++;
                continue;
            }

            try {

                var poster =
                        screenshotService.generatePoster(movie);

                if (poster.isPresent()) {

                    generated++;

                    System.out.printf(
                            "[SCREENSHOT] Generated: %s%n",
                            movie.displayTitle()
                    );

                } else {

                    failedMovies.add(movie);

                    System.err.printf(
                            "[SCREENSHOT] No frame extracted: %s%n",
                            movie.displayTitle()
                    );
                }

            } catch (IOException e) {

                failedMovies.add(movie);

                System.err.printf(
                        "[SCREENSHOT] Failed: %s: %s%n",
                        movie.displayTitle(),
                        e.getMessage()
                );
            }
        }

        System.out.printf(
                """
                
                ========================================
                POSTER GENERATION SUMMARY
                ========================================
                Total movies:       %d
                With TMDB poster:   %d
                Cached screenshots: %d
                New screenshots:    %d
                Without poster:     %d
                %n""",
                movies.size(),
                withTmdbPoster,
                cached,
                generated,
                failedMovies.size()
        );

        printMovieList(
                "MOVIES STILL WITHOUT POSTERS",
                failedMovies
        );

        System.out.println(
                "\n========================================"
        );
    }

    // --------------------------------------------------
    // Poster retrieval
    // --------------------------------------------------

    private Optional<Path> getTmdbPosterPath(
            Metadata movie
    ) {

        if (movie.posterPath() != null) {

            var path = Path.of(movie.posterPath());

            if (Files.isRegularFile(path)) {

                return Optional.of(path);
            }
        }

        if (movie.tmdbId() != null) {

            return TmdbService.getCachedPoster(
                    movie.tmdbId()
            );
        }

        return Optional.empty();
    }

    public Optional<Path> getPosterPath(
            Metadata movie
    ) {

        // Prefer real TMDB posters.

        var tmdbPoster = getTmdbPosterPath(movie);

        if (tmdbPoster.isPresent()) {

            return tmdbPoster;
        }

        // Otherwise use a generated screenshot.

        return screenshotService.getCachedPoster(movie);
    }

    public BufferedImage getTitleImage(
            Metadata movie
    ) throws IOException {

        var tmdbPoster = getTmdbPosterPath(movie);

        if (tmdbPoster.isPresent()) {

            try {

                var image = ImageIO.read(
                        tmdbPoster.get().toFile()
                );

                if (image != null) {
                    return image;
                }

            } catch (IOException e) {

                System.err.printf(
                        "Cannot read TMDB poster: %s%n",
                        movie.displayTitle()
                );
            }
        }

        var screenshot =
                screenshotService.getCachedPoster(movie);

        if (screenshot.isPresent()) {

            return ImageIO.read(
                    screenshot.get().toFile()
            );
        }

        return null;
    }

    public BufferedImage getTitleImage(
            String path
    ) throws IOException, SQLException {

        var movie = repository.findByPath(path);

        if (movie.isEmpty()) {
            return null;
        }

        return getTitleImage(movie.get());
    }

    public boolean hasPoster(Metadata movie) {

        return getPosterPath(movie).isPresent();
    }

    public boolean hasGeneratedPoster(Metadata movie) {

        return getTmdbPosterPath(movie).isEmpty()
                && screenshotService.getCachedPoster(movie)
                        .isPresent();
    }

    // --------------------------------------------------
    // Reporting
    // --------------------------------------------------

    private void printMovieList(
            String heading,
            List<Metadata> movies
    ) {

        if (movies.isEmpty()) {
            return;
        }

        System.out.printf(
                "%n%s (%d)%n",
                heading,
                movies.size()
        );

        System.out.println(
                "----------------------------------------"
        );

        for (var movie : movies) {

            System.out.printf(
                    "%s%s%n",
                    movie.displayTitle(),
                    movie.year() != null
                            ? " (" + movie.year() + ")"
                            : ""
            );
        }
    }

    // --------------------------------------------------
    // Collection access
    // --------------------------------------------------

    public List<Metadata> getCollection()
            throws SQLException {

        return repository.findAll();
    }

    public Optional<Metadata> getMovie(
            String path
    ) throws SQLException {

        return repository.findByPath(path);
    }

    public List<Metadata> search(
            String title
    ) throws SQLException {

        return repository.findByTitle(title);
    }

    public List<Metadata> getUnwatched()
            throws SQLException {

        return repository.findUnwatched();
    }

    public List<Metadata> getMoviesWithoutTmdbMetadata()
            throws SQLException {

        return repository.findWithoutTmdbMetadata();
    }

    public List<Metadata> getMoviesWithoutPosters()
            throws SQLException {

        return repository.findAll()
                .stream()
                .filter(movie -> !hasPoster(movie))
                .toList();
    }

    public List<Metadata> getMoviesWithGeneratedPosters()
            throws SQLException {

        return repository.findAll()
                .stream()
                .filter(this::hasGeneratedPoster)
                .toList();
    }

    public void setWatched(
            String path,
            boolean watched
    ) throws SQLException {

        repository.setWatched(path, watched);
    }

    public void updateExternalMetadata(
            String path,
            String imdbId,
            String posterUrl,
            String description
    ) throws SQLException {

        repository.updateExternalMetadata(
                path,
                imdbId,
                posterUrl,
                description
        );
    }

    public long getCollectionSize()
            throws SQLException {

        return repository.count();
    }
}
