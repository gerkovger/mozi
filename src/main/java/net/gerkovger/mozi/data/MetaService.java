
package net.gerkovger.mozi.data;

import net.gerkovger.mozi.service.CollectionService;
import net.gerkovger.mozi.service.LocalMetadataService;
import net.gerkovger.mozi.service.ScreenshotService;
import net.gerkovger.mozi.service.TmdbService;
import net.gerkovger.mozi.util.Configuration;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class MetaService {

    // --------------------------------------------------
    // Configuration
    // --------------------------------------------------

    private static final Set<String> MOVIE_EXTENSIONS =
            Set.of("avi", "mp4", "mkv");

    private static final Pattern RELEASE_TAGS =
            Pattern.compile(
                    "(?i)[.\\s_-]+"
                            + "(480p|720p|1080[pi]|2160p|4k|"
                            + "BluRay|BDRip|BRRip|WEB[-.]?DL|"
                            + "WEBRip|HDTV|REMUX|x264|x265|"
                            + "HEVC|AVC)\\b.*"
            );

    private static final Pattern YEAR =
            Pattern.compile(
                    "\\s*[\\[(]?((?:19|20)\\d{2})[\\])]?\\s*$"
            );

    private static final Pattern SAMPLE =
            Pattern.compile(
                    "(?i)(?:^|[.\\s_-])sample(?:$|[.\\s_-])"
            );

    private static final Duration TMDB_METADATA_LIFETIME =
            Configuration.getDays(
                    "mozi.cache.lifetime.days",
                    30
            );

    private static final Path LOCAL_POSTER_CACHE =
            Configuration.getPath(
                    "mozi.local.poster.cache",
                    "~/.mozi/local-posters"
            );

    private static final List<String> LOCAL_POSTER_FILENAMES =
            List.of(
                    "poster.jpg",
                    "poster.png",
                    "poster.jpeg"
            );

    // --------------------------------------------------
    // Services
    // --------------------------------------------------

    private final MetadataRepository repository;

    private final CollectionService collectionService;

    private final ScreenshotService screenshotService =
            new ScreenshotService();

    private final LocalMetadataService localMetadataService =
            new LocalMetadataService();

    private TmdbService tmdbService;

    // --------------------------------------------------
    // Constructors
    // --------------------------------------------------

    public MetaService() throws SQLException {

        this(new CollectionService());
    }

    public MetaService(
            CollectionService collectionService
    ) throws SQLException {

        this.collectionService =
                Objects.requireNonNull(collectionService);

        this.repository = new MetadataRepository();
    }

    public CollectionService getCollectionService() {

        return collectionService;
    }

    public LocalMetadataService getLocalMetadataService() {

        return localMetadataService;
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

        refreshCollection(
                collectionService.getDefaultCollection()
        );
    }

    public void refreshCollection(
            Duration minimumRunningTime
    ) throws IOException, SQLException {

        var collection =
                collectionService.getDefaultCollection();

        refreshCollection(new MovieCollection(
                collection.id(),
                collection.title(),
                collection.root(),
                collection.cover(),
                minimumRunningTime
        ));
    }

    public void refreshCollection(
            String collectionId
    ) throws IOException, SQLException {

        refreshCollection(
                collectionService.requireCollection(
                        collectionId
                )
        );
    }

    public synchronized void refreshAllCollections()
            throws IOException, SQLException {

        var failedCollections = new ArrayList<String>();

        for (var collection :
                collectionService.getCollections()) {

            checkInterrupted();

            try {

                refreshCollection(collection);

            } catch (IOException e) {

                checkInterrupted();

                failedCollections.add(collection.id());

                System.err.printf(
                        "[COLLECTION] Refresh failed: %s: %s%n",
                        collection.title(),
                        e.getMessage()
                );
            }
        }

        if (!failedCollections.isEmpty()) {

            throw new IOException(
                    "Failed to refresh collections: "
                            + String.join(", ", failedCollections)
            );
        }
    }

    public synchronized void refreshCollection(
            MovieCollection collection
    ) throws IOException, SQLException {

        Objects.requireNonNull(collection);

        var collectionRoot = collection.root()
                .toAbsolutePath()
                .normalize();

        var minimumRunningTime =
                Objects.requireNonNull(
                        collection.minimumRunningTime()
                );

        if (minimumRunningTime.isNegative()) {

            throw new IllegalArgumentException(
                    "Minimum running time cannot be negative"
            );
        }

        if (!Files.isDirectory(collectionRoot)
                || !Files.isReadable(collectionRoot)) {

            throw new IOException(
                    "Collection root is unavailable: "
                            + collectionRoot
            );
        }

        System.out.printf(
                "%n[COLLECTION] Refreshing: %s%n",
                collection.title()
        );

        System.out.printf(
                "[COLLECTION] Root: %s%n",
                collectionRoot
        );

        long scanTime = System.currentTimeMillis();

        var existingMovies =
                repository.findAllAsMap();

        var existingMemberships =
                repository.findByCollectionAsMap(
                        collection.id()
                );

        var movies = new ArrayList<Metadata>();

        int added = 0;
        int updated = 0;
        int unchanged = 0;
        int excluded = 0;
        int discovered = 0;
        int localTitles = 0;
        int localPosters = 0;

        try (var paths = Files.find(
                collectionRoot,
                Integer.MAX_VALUE,
                this::isMovieFile
        )) {

            var iterator = paths.iterator();

            while (iterator.hasNext()) {

                checkInterrupted();

                var file = iterator.next();

                discovered++;

                var path = file.toAbsolutePath()
                        .normalize()
                        .toString();

                var attributes = Files.readAttributes(
                        file,
                        BasicFileAttributes.class
                );

                var existing = existingMovies.get(path);

                boolean reusable =
                        existing != null
                                && !hasChanged(
                                        existing,
                                        attributes
                                )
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
                            attributes,
                            scanTime,
                            existing
                    );
                }

                checkInterrupted();

                if (!matchesMinimumRunningTime(
                        metadata,
                        minimumRunningTime
                )) {

                    // Preserve existing membership if ffprobe
                    // temporarily failed.

                    if (metadata.runningTime() < 0
                            && existingMemberships.containsKey(path)) {

                        throw new IOException(
                                "Cannot determine running time: "
                                        + path
                        );
                    }

                    excluded++;
                    continue;
                }

                // Always refresh local metadata, even if
                // the movie file itself has not changed.

                metadata = applyLocalMetadata(metadata);

                if (metadata.hasLocalHungarianTitle()) {
                    localTitles++;
                }

                if (getLocalPosterPath(metadata).isPresent()) {
                    localPosters++;
                }

                movies.add(metadata);

                boolean localChanged =
                        existing != null
                                && (
                                !Objects.equals(
                                        existing.localHungarianTitle(),
                                        metadata.localHungarianTitle()
                                )
                                || !Objects.equals(
                                        existing.localPosterPath(),
                                        metadata.localPosterPath()
                                )
                        );

                if (!existingMemberships.containsKey(path)) {

                    added++;

                } else if (reusable && !localChanged) {

                    unchanged++;

                } else {

                    updated++;
                }
            }

        } catch (UncheckedIOException e) {

            throw e.getCause();
        }

        checkInterrupted();

        if (!Files.isDirectory(collectionRoot)
                || !Files.isReadable(collectionRoot)) {

            throw new IOException(
                    "Collection became unavailable during scan: "
                            + collectionRoot
            );
        }

        boolean allowEmpty = Configuration.getBoolean(
                "mozi.collection."
                        + collection.id()
                        + ".allowEmpty",
                false
        );

        if (discovered == 0
                && !existingMemberships.isEmpty()
                && !allowEmpty) {

            throw new IOException(
                    "Refusing to replace existing collection "
                            + collection.id()
                            + " with an empty scan. "
                            + "Check the collection mount."
            );
        }

        repository.refreshCollection(
                collection,
                movies,
                scanTime
        );

        System.out.printf("""
                
                ========================================
                COLLECTION REFRESH SUMMARY
                ========================================
                Collection: %s
                Root: %s
                Added: %d
                Updated: %d
                Unchanged: %d
                Excluded: %d
                Total: %d
                Local Hungarian titles: %d
                Local posters: %d
                Min. length: %d minutes
                ========================================
                %n""",
                collection.title(),
                collectionRoot,
                added,
                updated,
                unchanged,
                excluded,
                movies.size(),
                localTitles,
                localPosters,
                minimumRunningTime.toMinutes()
        );
    }

    // --------------------------------------------------
    // Filesystem scanning
    // --------------------------------------------------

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

        return Duration.ofSeconds(
                metadata.runningTime()
        ).compareTo(minimumRunningTime) >= 0;
    }

    private boolean isMovieFile(
            Path file,
            BasicFileAttributes attributes
    ) {

        if (!attributes.isRegularFile()) {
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
            BasicFileAttributes attributes
    ) {

        return existing.fileSize() != attributes.size()
                || existing.lastModified()
                != attributes.lastModifiedTime().toMillis();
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
                movie.hungarianTitle(),
                movie.localHungarianTitle(),
                movie.localPosterPath()
        );
    }

    private Metadata getMetadata(
            Path file,
            BasicFileAttributes attributes,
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
                && !hasChanged(existing, attributes)) {

            runningTime = existing.runningTime();
        }

        return new Metadata(
                file.toAbsolutePath()
                        .normalize()
                        .toString(),

                name,
                year,
                runningTime,
                attributes.size(),
                attributes.lastModifiedTime().toMillis(),
                scanTime,

                existing != null
                        ? existing.imdbId() : null,

                existing != null
                        ? existing.posterUrl() : null,

                existing != null
                        ? existing.description() : null,

                existing != null && existing.watched(),

                existing != null
                        ? existing.tmdbId() : null,

                existing != null
                        ? existing.posterPath() : null,

                existing != null
                        ? existing.tmdbLastUpdated() : 0,

                existing != null
                        ? existing.hungarianTitle() : null,

                existing != null
                        ? existing.localHungarianTitle() : null,

                existing != null
                        ? existing.localPosterPath() : null
        );
    }

    // --------------------------------------------------
    // Running time detection
    // --------------------------------------------------

    private long getRunningTime(Path file) {

        Process process = null;

        try {

            process = new ProcessBuilder(
                    "ffprobe",
                    "-v", "error",
                    "-show_entries", "format=duration",
                    "-of",
                    "default=noprint_wrappers=1:nokey=1",
                    file.toAbsolutePath().toString()
            )
                    .redirectError(
                            ProcessBuilder.Redirect.DISCARD
                    )
                    .start();

            if (!process.waitFor(15, TimeUnit.SECONDS)) {

                System.err.printf(
                        "[FFPROBE] Timeout: %s%n",
                        file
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

            System.err.printf(
                    "[FFPROBE] Cannot determine running time: %s%n",
                    file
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
    // Local metadata refresh
    // --------------------------------------------------

    public synchronized void refreshLocalMetadata()
            throws SQLException, IOException {

        refreshLocalMetadata(
                repository.findAllCollectionMovies()
        );
    }

    public synchronized void refreshLocalMetadata(
            MovieCollection collection
    ) throws SQLException, IOException {

        refreshLocalMetadata(
                repository.findByCollection(collection.id())
        );
    }

    public synchronized void refreshLocalMetadata(
            String collectionId
    ) throws SQLException, IOException {

        refreshLocalMetadata(
                collectionService.requireCollection(
                        collectionId
                )
        );
    }

    private void refreshLocalMetadata(
            List<Metadata> movies
    ) throws SQLException, IOException {

        if (!localMetadataService.isEnabled()) {

            System.out.println(
                    "[LOCAL] Local metadata is disabled"
            );

            return;
        }

        int updated = 0;
        int titles = 0;
        int posters = 0;
        int unavailable = 0;

        for (var movie : movies) {

            checkInterrupted();

            // Do not clear existing metadata if the NAS
            // or the movie file is unavailable.

            if (!Files.isRegularFile(Path.of(movie.path()))) {

                unavailable++;
                continue;
            }

            var refreshed = applyLocalMetadata(movie);

            boolean changed =
                    !Objects.equals(
                            movie.localHungarianTitle(),
                            refreshed.localHungarianTitle()
                    )
                    || !Objects.equals(
                            movie.localPosterPath(),
                            refreshed.localPosterPath()
                    );

            if (changed) {

                repository.updateLocalMetadata(
                        movie.path(),
                        refreshed.localHungarianTitle(),
                        refreshed.localPosterPath()
                );

                updated++;
            }

            if (refreshed.hasLocalHungarianTitle()) {
                titles++;
            }

            if (getLocalPosterPath(refreshed).isPresent()) {
                posters++;
            }
        }

        System.out.printf("""
                
                ========================================
                LOCAL METADATA REFRESH SUMMARY
                ========================================
                Total movies: %d
                Updated: %d
                Local Hungarian titles: %d
                Local posters: %d
                Unavailable movies: %d
                ========================================
                %n""",
                movies.size(),
                updated,
                titles,
                posters,
                unavailable
        );
    }

    private Metadata applyLocalMetadata(
            Metadata movie
    ) {

        if (!localMetadataService.isEnabled()) {

            // Keep stored values when disabled.
            // They are ignored by the display methods.

            return movie;
        }

        var movieFile = Path.of(movie.path());

        var directory = movieFile.toAbsolutePath()
                .normalize()
                .getParent();

        if (directory == null
                || !Files.isRegularFile(movieFile)
                || !Files.isReadable(directory)) {

            return movie;
        }

        String localTitle = movie.localHungarianTitle();
        String localPoster = movie.localPosterPath();

        // Read title and poster independently, so a broken
        // movie.info does not prevent poster discovery.

        try {

            localTitle = localMetadataService
                    .getHungarianTitle(movie)
                    .orElse(null);

        } catch (IOException e) {

            // Preserve the previous title on a read error.

            System.err.printf(
                    "[LOCAL] Cannot read movie.info: %s: %s%n",
                    movie.title(),
                    e.getMessage()
            );
        }

        try {

            localPoster = cacheLocalPoster(movie)
                    .map(Path::toString)
                    .orElse(null);

        } catch (IOException e) {

            // Preserve the previous cached poster
            // on a filesystem or decoding error.

            System.err.printf(
                    "[LOCAL] Cannot cache poster: %s: %s%n",
                    movie.title(),
                    e.getMessage()
            );
        }

        if (!Objects.equals(
                movie.localHungarianTitle(),
                localTitle
        )) {

            System.out.printf(
                    "[LOCAL] Hungarian title: %s -> %s%n",
                    movie.title(),
                    localTitle
            );
        }

        return movie.withLocalMetadata(
                localTitle,
                localPoster
        );
    }

    // --------------------------------------------------
    // Local poster caching
    // --------------------------------------------------

    private Optional<Path> cacheLocalPoster(
            Metadata movie
    ) throws IOException {

        if (!localMetadataService.isEnabled()) {
            return Optional.empty();
        }

        var directory = Path.of(movie.path())
                .toAbsolutePath()
                .normalize()
                .getParent();

        if (directory == null) {
            return Optional.empty();
        }

        IOException lastError = null;

        // Try each supported filename independently.
        // An invalid JPG must not hide a valid PNG.

        for (var filename : LOCAL_POSTER_FILENAMES) {

            var source = directory.resolve(filename);

            if (Files.notExists(
                    source,
                    LinkOption.NOFOLLOW_LINKS
            )) {

                continue;
            }

            if (!Files.isRegularFile(source)
                    || !Files.isReadable(source)) {

                lastError = new IOException(
                        "Cannot read local poster: " + source
                );

                continue;
            }

            try {

                return Optional.of(
                        cacheLocalPosterFile(source)
                );

            } catch (IOException e) {

                lastError = e;

                System.err.printf(
                        "[LOCAL] Invalid poster: %s: %s%n",
                        source,
                        e.getMessage()
                );
            }
        }

        if (lastError != null) {
            throw lastError;
        }

        // All supported poster files are absent.

        return Optional.empty();
    }

    private Path cacheLocalPosterFile(
            Path source
    ) throws IOException {

        var attributes = Files.readAttributes(
                source,
                BasicFileAttributes.class
        );

        var cacheKey = createLocalPosterCacheKey(
                source,
                attributes
        );

        Files.createDirectories(LOCAL_POSTER_CACHE);

        var target = LOCAL_POSTER_CACHE
                .resolve(cacheKey + ".jpg")
                .toAbsolutePath()
                .normalize();

        if (Files.isRegularFile(target)
                && Files.size(target) > 0) {

            return target;
        }

        var original = ImageIO.read(source.toFile());

        if (original == null) {

            throw new IOException(
                    "Unsupported or invalid image: " + source
            );
        }

        var image = prepareLocalPoster(original);

        var temporary = Files.createTempFile(
                LOCAL_POSTER_CACHE,
                "poster-",
                ".tmp"
        );

        try {

            if (!ImageIO.write(
                    image,
                    "jpg",
                    temporary.toFile()
            )) {

                throw new IOException(
                        "No JPEG image writer available"
                );
            }

            // Do not cache an image under an outdated key
            // if the source changed while it was being read.

            var currentAttributes = Files.readAttributes(
                    source,
                    BasicFileAttributes.class
            );

            if (attributes.size() != currentAttributes.size()
                    || !attributes.lastModifiedTime().equals(
                            currentAttributes.lastModifiedTime()
                    )) {

                throw new IOException(
                        "Poster changed during caching: " + source
                );
            }

            moveAtomically(temporary, target);

            System.out.printf(
                    "[LOCAL] Cached poster: %s%n",
                    source
            );

            return target;

        } finally {

            Files.deleteIfExists(temporary);
        }
    }

    private BufferedImage prepareLocalPoster(
            BufferedImage original
    ) {

        int maxWidth = Configuration.getInt(
                "mozi.local.poster.maxWidth",
                1000,
                32,
                10000
        );

        int maxHeight = Configuration.getInt(
                "mozi.local.poster.maxHeight",
                1500,
                32,
                10000
        );

        double scale = Math.min(
                1.0,
                Math.min(
                        (double) maxWidth / original.getWidth(),
                        (double) maxHeight / original.getHeight()
                )
        );

        int width = Math.max(
                1,
                (int) Math.round(original.getWidth() * scale)
        );

        int height = Math.max(
                1,
                (int) Math.round(original.getHeight() * scale)
        );

        var image = new BufferedImage(
                width,
                height,
                BufferedImage.TYPE_INT_RGB
        );

        var graphics = image.createGraphics();

        try {

            graphics.setColor(Color.BLACK);

            graphics.fillRect(
                    0,
                    0,
                    width,
                    height
            );

            graphics.setRenderingHint(
                    java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC
            );

            graphics.setRenderingHint(
                    java.awt.RenderingHints.KEY_RENDERING,
                    java.awt.RenderingHints.VALUE_RENDER_QUALITY
            );

            graphics.drawImage(
                    original,
                    0,
                    0,
                    width,
                    height,
                    null
            );

        } finally {

            graphics.dispose();
        }

        return image;
    }

    private String createLocalPosterCacheKey(
            Path source,
            BasicFileAttributes attributes
    ) {

        var identity =
                source.toAbsolutePath().normalize()
                        + "\n"
                        + attributes.size()
                        + "\n"
                        + attributes.lastModifiedTime()
                        + "\n"
                        + Configuration.getInt(
                                "mozi.local.poster.maxWidth",
                                1000, 32, 10000
                        )
                        + "\n"
                        + Configuration.getInt(
                                "mozi.local.poster.maxHeight",
                                1500, 32, 10000
                        );

        try {

            var digest = MessageDigest.getInstance(
                    "SHA-256"
            );

            return HexFormat.of().formatHex(
                    digest.digest(
                            identity.getBytes(
                                    StandardCharsets.UTF_8
                            )
                    )
            );

        } catch (NoSuchAlgorithmException e) {

            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    e
            );
        }
    }

    private void moveAtomically(
            Path source,
            Path target
    ) throws IOException {

        try {

            Files.move(
                    source,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );

        } catch (AtomicMoveNotSupportedException e) {

            Files.move(
                    source,
                    target,
                    StandardCopyOption.REPLACE_EXISTING
            );
        }
    }

    // --------------------------------------------------
    // External metadata refresh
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

        // Refresh local metadata first, allowing movie.info
        // and poster files to be added independently.

        refreshLocalMetadata();

        refreshExternalMetadata(
                repository.findAllCollectionMovies(),
                force
        );
    }

    public void refreshExternalMetadata(
            MovieCollection collection
    ) throws IOException, SQLException,
            InterruptedException {

        refreshExternalMetadata(collection, false);
    }

    public synchronized void refreshExternalMetadata(
            MovieCollection collection,
            boolean force
    ) throws IOException, SQLException,
            InterruptedException {

        refreshLocalMetadata(collection);

        refreshExternalMetadata(
                repository.findByCollection(collection.id()),
                force
        );
    }

    private void refreshExternalMetadata(
            List<Metadata> movies,
            boolean force
    ) throws IOException, SQLException,
            InterruptedException {

        var notFoundMovies = new ArrayList<Metadata>();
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

            generateMissingPosters(movies);
            printEffectiveMetadataSummary(movies);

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
                    continue;
                }

                var result = resolveTmdbMovie(
                        tmdb,
                        movie
                );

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

        var refreshedMovies = new ArrayList<Metadata>();

        for (var movie : movies) {

            repository.findByPath(movie.path())
                    .ifPresent(refreshedMovies::add);
        }

        System.out.printf("""
                
                ========================================
                TMDB REFRESH SUMMARY
                ========================================
                Total movies: %d
                Updated: %d
                Skipped: %d
                Not found: %d
                Failed requests: %d
                ========================================
                %n""",
                movies.size(),
                updated,
                skipped,
                notFoundMovies.size(),
                failedMovies.size()
        );

        printMovieList(
                "MOVIES NOT FOUND IN TMDB",
                notFoundMovies
        );

        printMovieList(
                "FAILED TMDB REQUESTS",
                failedMovies
        );

        generateMissingPosters(refreshedMovies);

        printEffectiveMetadataSummary(refreshedMovies);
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

        // A manually supplied poster already fills
        // the missing poster requirement.

        if (getLocalPosterPath(movie).isPresent()) {

            return Optional.of(existing);
        }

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

        // Continue attempting to obtain a TMDB identifier
        // and description even when local metadata exists.

        if (movie.tmdbId() == null) {
            return true;
        }

        long age = System.currentTimeMillis()
                - movie.tmdbLastUpdated();

        if (age >= TMDB_METADATA_LIFETIME.toMillis()) {
            return true;
        }

        // Missing effective Hungarian title.

        if (!movie.hasHungarianTitle()) {
            return true;
        }

        var tmdbPoster = getTmdbPosterPath(movie);

        boolean validTmdbPoster =
                tmdbPoster.isPresent()
                        && TmdbService.isCacheValid(
                                tmdbPoster.get()
                        );

        if (validTmdbPoster
                && movie.posterUrl() != null
                && !movie.posterUrl().isBlank()) {

            return false;
        }

        // A local poster is sufficient until the next
        // scheduled TMDB metadata refresh.

        return getLocalPosterPath(movie).isEmpty();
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

        boolean downloadFailed = false;

        if (TmdbService.hasPoster(movie)) {

            try {

                posterPath = getTmdbService()
                        .cachePoster(movie)
                        .map(path ->
                                path.toAbsolutePath().toString()
                        )
                        .orElse(null);

                downloadFailed = posterPath == null;

            } catch (IOException e) {

                downloadFailed = true;

                System.err.printf(
                        "[TMDB] Poster download failed: %s: %s%n",
                        movie.displayTitle(),
                        e.getMessage()
                );
            }
        }

        if (posterPath == null && sameMovie) {

            posterPath = getTmdbPosterPath(existing)
                    .map(path ->
                            path.toAbsolutePath().toString()
                    )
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

        if (downloadFailed) {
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

        // Only TMDB fields are updated.
        // Local metadata remains untouched.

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

        if (getTitleImage(updated) == null) {
            screenshotService.generatePoster(updated);
        }
    }

    // --------------------------------------------------
    // Screenshot generation
    // --------------------------------------------------

    public synchronized void generateMissingPosters()
            throws SQLException, InterruptedException {

        generateMissingPosters(
                repository.findAllCollectionMovies()
        );
    }

    public synchronized void generateMissingPosters(
            MovieCollection collection
    ) throws SQLException, InterruptedException {

        generateMissingPosters(
                repository.findByCollection(collection.id())
        );
    }

    private void generateMissingPosters(
            List<Metadata> movies
    ) throws InterruptedException {

        var failedMovies = new ArrayList<Metadata>();

        int generated = 0;
        int cached = 0;
        int withTmdbPoster = 0;
        int withLocalPoster = 0;

        for (var movie : movies) {

            if (Thread.currentThread().isInterrupted()) {

                throw new InterruptedException(
                        "Screenshot generation interrupted"
                );
            }

            var primaryPoster = getReadablePrimaryPoster(movie);

            if (primaryPoster.isPresent()) {

                if (primaryPoster.get().source()
                        == PosterSource.LOCAL) {

                    withLocalPoster++;

                } else {

                    withTmdbPoster++;
                }

                continue;
            }

            var screenshot =
                    screenshotService.getCachedPoster(movie);

            if (screenshot.isPresent()) {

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

        System.out.printf("""
                
                ========================================
                POSTER GENERATION SUMMARY
                ========================================
                Total movies: %d
                With TMDB poster: %d
                With local poster: %d
                Cached screenshots: %d
                New screenshots: %d
                Without poster: %d
                ========================================
                %n""",
                movies.size(),
                withTmdbPoster,
                withLocalPoster,
                cached,
                generated,
                failedMovies.size()
        );

        printMovieList(
                "MOVIES STILL WITHOUT POSTERS",
                failedMovies
        );
    }

    // --------------------------------------------------
    // Poster source selection
    // --------------------------------------------------

    public enum PosterSource {

        TMDB,
        LOCAL,
        SCREENSHOT,
        NONE
    }

    private record PosterCandidate(
            Path path,
            PosterSource source
    ) {}

    private record LoadedPoster(
            BufferedImage image,
            PosterSource source
    ) {}

    private Optional<Path> getExistingPosterPath(
            String value
    ) {

        if (value == null || value.isBlank()) {
            return Optional.empty();
        }

        var path = Path.of(value);

        if (Files.isRegularFile(path)
                && Files.isReadable(path)) {

            return Optional.of(path);
        }

        return Optional.empty();
    }

    private Optional<Path> getTmdbPosterPath(
            Metadata movie
    ) {

        var storedPoster = getExistingPosterPath(
                movie.posterPath()
        );

        if (storedPoster.isPresent()) {
            return storedPoster;
        }

        if (movie.tmdbId() != null) {

            return TmdbService.getCachedPoster(
                    movie.tmdbId()
            );
        }

        return Optional.empty();
    }

    public Optional<Path> getLocalPosterPath(
            Metadata movie
    ) {

        if (!localMetadataService.isEnabled()) {
            return Optional.empty();
        }

        return getExistingPosterPath(
                movie.localPosterPath()
        );
    }

    private List<PosterCandidate> getPrimaryPosterCandidates(
            Metadata movie
    ) {

        var candidates = new ArrayList<PosterCandidate>();

        var tmdbPoster = getTmdbPosterPath(movie);
        var localPoster = getLocalPosterPath(movie);

        if (localMetadataService.isPreferred()) {

            localPoster.ifPresent(path ->
                    candidates.add(new PosterCandidate(
                            path,
                            PosterSource.LOCAL
                    ))
            );

            tmdbPoster.ifPresent(path ->
                    candidates.add(new PosterCandidate(
                            path,
                            PosterSource.TMDB
                    ))
            );

        } else {

            tmdbPoster.ifPresent(path ->
                    candidates.add(new PosterCandidate(
                            path,
                            PosterSource.TMDB
                    ))
            );

            localPoster.ifPresent(path ->
                    candidates.add(new PosterCandidate(
                            path,
                            PosterSource.LOCAL
                    ))
            );
        }

        return candidates;
    }

    private List<PosterCandidate> getPosterCandidates(
            Metadata movie
    ) {

        var candidates = getPrimaryPosterCandidates(movie);

        screenshotService.getCachedPoster(movie)
                .ifPresent(path ->
                        candidates.add(new PosterCandidate(
                                path,
                                PosterSource.SCREENSHOT
                        ))
                );

        return candidates;
    }

    private Optional<LoadedPoster> loadFirstReadablePoster(
            List<PosterCandidate> candidates
    ) {

        for (var candidate : candidates) {

            try {

                var image = ImageIO.read(
                        candidate.path().toFile()
                );

                if (image != null) {

                    return Optional.of(new LoadedPoster(
                            image,
                            candidate.source()
                    ));
                }

                System.err.printf(
                        "[POSTER] Invalid image: %s%n",
                        candidate.path()
                );

            } catch (IOException e) {

                System.err.printf(
                        "[POSTER] Cannot read %s: %s%n",
                        candidate.path(),
                        e.getMessage()
                );
            }
        }

        return Optional.empty();
    }

    private Optional<LoadedPoster> getReadablePrimaryPoster(
            Metadata movie
    ) {

        return loadFirstReadablePoster(
                getPrimaryPosterCandidates(movie)
        );
    }

    public Optional<Path> getPosterPath(
            Metadata movie
    ) {

        // Lightweight path lookup.
        // Actual image decoding is handled by getTitleImage.

        return getPosterCandidates(movie)
                .stream()
                .map(PosterCandidate::path)
                .findFirst();
    }

    public PosterSource getPosterSource(
            Metadata movie
    ) {

        return getPosterCandidates(movie)
                .stream()
                .map(PosterCandidate::source)
                .findFirst()
                .orElse(PosterSource.NONE);
    }

    public BufferedImage getTitleImage(
            Metadata movie
    ) throws IOException {

        return loadFirstReadablePoster(
                getPosterCandidates(movie)
        )
                .map(LoadedPoster::image)
                .orElse(null);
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

    public boolean hasLocalPoster(Metadata movie) {

        return getLocalPosterPath(movie).isPresent();
    }

    public boolean hasGeneratedPoster(Metadata movie) {

        return getPosterSource(movie)
                == PosterSource.SCREENSHOT;
    }

    public boolean hasTmdbPoster(Metadata movie) {

        return getTmdbPosterPath(movie).isPresent();
    }

    // --------------------------------------------------
    // Collection cover images
    // --------------------------------------------------

    public BufferedImage getCollectionImage(
            MovieCollection collection
    ) throws IOException, SQLException {

        if (collectionService.hasCover(collection)) {

            try {

                var image = ImageIO.read(
                        collection.cover().toFile()
                );

                if (image != null) {
                    return image;
                }

            } catch (IOException e) {

                System.err.printf(
                        "[COLLECTION] Cannot read cover: %s%n",
                        collection.cover()
                );
            }
        }

        // Use the effective poster of the first movie
        // with a readable poster.

        for (var movie : getCollection(collection)) {

            if (!hasPoster(movie)) {
                continue;
            }

            var image = getTitleImage(movie);

            if (image != null) {
                return image;
            }
        }

        return null;
    }

    // --------------------------------------------------
    // Collection access
    // --------------------------------------------------

    public List<MovieCollection> getCollections() {

        return collectionService.getCollections();
    }

    public List<Metadata> getCollection()
            throws SQLException {

        return getCollection(
                collectionService.getDefaultCollection()
        );
    }

    public List<Metadata> getCollection(
            MovieCollection collection
    ) throws SQLException {

        return repository.findByCollection(
                collection.id()
        );
    }

    public List<Metadata> getCollection(
            String collectionId
    ) throws SQLException {

        return getCollection(
                collectionService.requireCollection(
                        collectionId
                )
        );
    }

    public List<Metadata> getAllMovies()
            throws SQLException {

        return repository.findAllCollectionMovies();
    }

    public long getCollectionSize()
            throws SQLException {

        return getCollectionSize(
                collectionService.getDefaultCollection()
        );
    }

    public long getCollectionSize(
            MovieCollection collection
    ) throws SQLException {

        return repository.countByCollection(
                collection.id()
        );
    }

    public long getCollectionSize(
            String collectionId
    ) throws SQLException {

        return getCollectionSize(
                collectionService.requireCollection(
                        collectionId
                )
        );
    }

    // --------------------------------------------------
    // Movie queries
    // --------------------------------------------------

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

    public List<Metadata> search(
            MovieCollection collection,
            String title
    ) throws SQLException {

        return repository.findByTitle(
                collection.id(),
                title
        );
    }

    public List<Metadata> getUnwatched()
            throws SQLException {

        return repository.findUnwatched();
    }

    public List<Metadata> getUnwatched(
            MovieCollection collection
    ) throws SQLException {

        return repository.findUnwatchedByCollection(
                collection.id()
        );
    }

    public List<Metadata> getMoviesWithoutTmdbMetadata()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(movie -> movie.tmdbId() == null)
                .toList();
    }

    public List<Metadata> getMoviesWithoutHungarianTitle()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(movie -> !movie.hasHungarianTitle())
                .toList();
    }

    public List<Metadata> getMoviesWithoutHungarianTitle(
            MovieCollection collection
    ) throws SQLException {

        return getCollection(collection)
                .stream()
                .filter(movie -> !movie.hasHungarianTitle())
                .toList();
    }

    public List<Metadata> getMoviesWithoutPosters()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(movie -> !hasPoster(movie))
                .toList();
    }

    public List<Metadata> getMoviesWithoutPosters(
            MovieCollection collection
    ) throws SQLException {

        return getCollection(collection)
                .stream()
                .filter(movie -> !hasPoster(movie))
                .toList();
    }

    public List<Metadata> getMoviesWithGeneratedPosters()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(this::hasGeneratedPoster)
                .toList();
    }

    public List<Metadata> getMoviesWithGeneratedPosters(
            MovieCollection collection
    ) throws SQLException {

        return getCollection(collection)
                .stream()
                .filter(this::hasGeneratedPoster)
                .toList();
    }

    public List<Metadata> getMoviesWithLocalMetadata()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(movie ->
                        movie.hasLocalHungarianTitle()
                                || movie.hasLocalPoster()
                )
                .toList();
    }

    public List<Metadata> getMoviesWithLocalPosters()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(this::hasLocalPoster)
                .toList();
    }

    public List<Metadata> getMoviesWithLocalHungarianTitle()
            throws SQLException {

        return getAllMovies()
                .stream()
                .filter(Metadata::hasLocalHungarianTitle)
                .toList();
    }

    // --------------------------------------------------
    // Metadata updates
    // --------------------------------------------------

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

    // --------------------------------------------------
    // Database maintenance
    // --------------------------------------------------

    public List<Metadata> getOrphanedMovies()
            throws SQLException {

        return repository.findOrphanedMovies();
    }

    public synchronized int deleteOrphanedMovies()
            throws SQLException {

        return repository.deleteOrphanedMovies();
    }

    // --------------------------------------------------
    // Diagnostics
    // --------------------------------------------------

    private void printEffectiveMetadataSummary(
            List<Metadata> movies
    ) {

        var withoutHungarianTitle =
                new ArrayList<Metadata>();

        var withoutPrimaryPoster =
                new ArrayList<Metadata>();

        var withoutPoster =
                new ArrayList<Metadata>();

        int tmdbPosters = 0;
        int localPosters = 0;
        int screenshots = 0;
        int localTitles = 0;

        for (var movie : movies) {

            if (!movie.hasHungarianTitle()) {

                withoutHungarianTitle.add(movie);
            }

            if (movie.hasLocalHungarianTitle()) {

                localTitles++;
            }

            if (!hasTmdbPoster(movie)
                    && !hasLocalPoster(movie)) {

                withoutPrimaryPoster.add(movie);
            }

            switch (getPosterSource(movie)) {

                case TMDB -> tmdbPosters++;
                case LOCAL -> localPosters++;
                case SCREENSHOT -> screenshots++;
                case NONE -> withoutPoster.add(movie);
            }
        }

        System.out.printf("""
                
                ========================================
                EFFECTIVE METADATA SUMMARY
                ========================================
                Total movies: %d
                Local Hungarian titles: %d
                Without Hungarian title: %d
                TMDB posters displayed: %d
                Local posters displayed: %d
                Generated posters displayed: %d
                Without any poster: %d
                ========================================
                %n""",
                movies.size(),
                localTitles,
                withoutHungarianTitle.size(),
                tmdbPosters,
                localPosters,
                screenshots,
                withoutPoster.size()
        );

        printMovieList(
                "MOVIES WITHOUT HUNGARIAN TITLE",
                withoutHungarianTitle
        );

        printMovieList(
                "MOVIES WITHOUT TMDB OR LOCAL POSTER",
                withoutPrimaryPoster
        );

        printMovieList(
                "MOVIES WITHOUT ANY POSTER",
                withoutPoster
        );
    }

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
}
