package net.gerkovger.mozi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.gerkovger.mozi.util.Configuration;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

public class TmdbService {

    private static final String API_URL =
            "https://api.themoviedb.org/3";

    private static final String IMAGE_URL =
            "https://image.tmdb.org/t/p/w500";

    private static final Path POSTER_CACHE =
            Configuration.getPath(
                    "mozi.tmdb.poster.cache",
                    "posters"
            );

    public static final Duration CACHE_LIFETIME =
            Duration.ofDays(30);

    private static final Duration REQUEST_TIMEOUT =
            Duration.ofSeconds(20);

    private static final int MAX_SEARCH_CANDIDATES = 20;
    private static final int MAX_SEARCH_REQUESTS = 40;

    private static final double MIN_TITLE_SIMILARITY = 0.88;

    private static final List<String> SEARCH_LANGUAGES =
            List.of("en-US", "hu-HU");

    // --------------------------------------------------
    // Generic release filename patterns
    // --------------------------------------------------

    private static final Pattern POTENTIAL_RELEASE_PREFIX =
            Pattern.compile(
                    "^[a-zA-Z0-9]{2,20}-\\s*(?=\\p{L})"
            );

    private static final Pattern TECHNICAL_TAGS =
            Pattern.compile(
                    "(?i)[\\s._-]+(?:"
                            + "480[pi]?|576[pi]?|720[pi]?|"
                            + "1080[pi]?|2160[pi]?|4320[pi]?|"
                            + "4K|8K|"
                            + "HUN|ENG|MULTI|DUAL|CUSTOM|"
                            + "DVDRIP|DVD|BDRIP|BRRIP|BLURAY|"
                            + "WEB[-._ ]?DL|WEBRIP|"
                            + "HDTV|REMUX|"
                            + "XVID|DIVX|X264|X265|"
                            + "H[._]?264|H[._]?265|"
                            + "HEVC|AVC|AV1|"
                            + "AAC|AC3|EAC3|DTS|"
                            + "HDR|HDR10|DV|"
                            + "PROPER|REPACK|"
                            + "EXTENDED|UNRATED|"
                            + "DIRECTORS[\\s._-]+CUT|"
                            + "READ[\\s._-]+NFO"
                            + ")\\b.*$"
            );

    private static final Pattern READ_NFO =
            Pattern.compile(
                    "(?i)(?<![\\p{L}\\p{N}])"
                            + "READ[\\s._-]+NFO"
                            + "(?![\\p{L}\\p{N}])"
            );

    private static final Pattern RESOLUTION_SUFFIX =
            Pattern.compile(
                    "(?i)[\\s._-]+"
                            + "(?:480|576|720|1080|2160|4320)"
                            + "[pi]?[\\s._-]*$"
            );

    private static final Pattern SEARCH_YEAR =
            Pattern.compile(
                    "[\\s._-]+[\\[(]?"
                            + "((?:19|20)\\d{2})"
                            + "[\\])]?\\s*$"
            );

    private static final Pattern LETTER_NUMBER_BOUNDARY =
            Pattern.compile(
                    "(?<=\\p{L})(?=\\p{N})"
                            + "|(?<=\\p{N})(?=\\p{L})"
            );

    private final String apiKey;
    private final HttpClient client;
    private final ObjectMapper mapper;

    public TmdbService() throws IOException {
        this(System.getenv("TMDB_API_KEY"));
    }

    public TmdbService(String apiKey) throws IOException {

        if (apiKey == null || apiKey.isBlank()) {

            throw new IllegalStateException(
                    "TMDB_API_KEY is not configured"
            );
        }

        this.apiKey = apiKey.strip();

        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        mapper = new ObjectMapper();

        Files.createDirectories(POSTER_CACHE);
    }

    // --------------------------------------------------
    // Movie search
    // --------------------------------------------------

    public Optional<TmdbMovie> findMovie(
            String title,
            Integer year
    ) throws IOException, InterruptedException {

        if (title == null || title.isBlank()) {
            return Optional.empty();
        }

        var candidates = createSearchCandidates(
                title,
                year
        );

        Map<Long, TmdbMovie> movieCache = new HashMap<>();

        Optional<TmdbMovie> fallback = Optional.empty();

        int attempts = 0;

        search:
        for (var candidate : candidates) {

            for (var language : SEARCH_LANGUAGES) {

                if (Thread.currentThread().isInterrupted()) {

                    throw new InterruptedException(
                            "TMDB search interrupted"
                    );
                }

                if (attempts >= MAX_SEARCH_REQUESTS) {
                    break search;
                }

                attempts++;

                System.out.printf(
                        "[TMDB] Searching: \"%s\" "
                                + "(%s), language=%s%n",
                        candidate.title(),
                        candidate.year(),
                        language
                );

                var result = findMovieInternal(
                        candidate,
                        language,
                        movieCache
                );

                if (result.isEmpty()) {
                    continue;
                }

                var movie = result.get();

                if (hasPoster(movie)) {

                    System.out.printf(
                            "[TMDB] Found: \"%s\" "
                                    + "-> \"%s\" (%d)%n",
                            candidate.title(),
                            movie.displayTitle(),
                            movie.tmdbId()
                    );

                    if (!candidate.title().equals(
                            title.strip()
                    )) {

                        System.out.printf(
                                "[TMDB] Fallback successful: "
                                        + "\"%s\" -> \"%s\"%n",
                                title,
                                candidate.title()
                        );
                    }

                    return result;
                }

                if (fallback.isEmpty()) {
                    fallback = result;
                }
            }
        }

        System.out.printf(
                "[TMDB] No poster found for \"%s\" "
                        + "after %d search attempts%n",
                title,
                attempts
        );

        return fallback;
    }

    // --------------------------------------------------
    // Generate temporary search candidates
    // --------------------------------------------------

    private LinkedHashSet<SearchCandidate>
    createSearchCandidates(
            String title,
            Integer year
    ) {

        var candidates =
                new LinkedHashSet<SearchCandidate>();

        var pending =
                new ArrayDeque<SearchCandidate>();

        var original = new SearchCandidate(
                title.strip(),
                year
        );

        addCandidate(candidates, pending, original);

        List<UnaryOperator<String>> cleaners = List.of(
                this::cleanReadNfo,
                this::cleanResolution,
                this::cleanTechnicalTags,
                this::normalizeSeparators,
                this::separateLettersAndNumbers,
                this::cleanPotentialReleasePrefix,
                this::removeAccents
        );

        addCandidate(
                candidates,
                pending,
                extractSearchYear(original)
        );

        for (var cleaner : cleaners) {

            var candidate = new SearchCandidate(
                    cleaner.apply(original.title()),
                    original.year()
            );

            addCandidate(
                    candidates,
                    pending,
                    candidate
            );

            addCandidate(
                    candidates,
                    pending,
                    extractSearchYear(candidate)
            );
        }

        // Fully cleaned alternative.
        var cleaned = title.strip();

        String previous;

        do {

            previous = cleaned;

            for (var cleaner : cleaners) {
                cleaned = cleaner.apply(cleaned);
            }

        } while (!cleaned.equals(previous));

        addCandidate(
                candidates,
                pending,
                extractSearchYear(
                        new SearchCandidate(cleaned, year)
                )
        );

        // Generate unique combinations.
        while (!pending.isEmpty()
                && candidates.size()
                < MAX_SEARCH_CANDIDATES) {

            var current = pending.removeFirst();

            addCandidate(
                    candidates,
                    pending,
                    extractSearchYear(current)
            );

            for (var cleaner : cleaners) {

                var candidate = new SearchCandidate(
                        cleaner.apply(current.title()),
                        current.year()
                );

                addCandidate(
                        candidates,
                        pending,
                        candidate
                );

                addCandidate(
                        candidates,
                        pending,
                        extractSearchYear(candidate)
                );

                if (candidates.size()
                        >= MAX_SEARCH_CANDIDATES) {

                    break;
                }
            }
        }

        return candidates;
    }

    private void addCandidate(
            LinkedHashSet<SearchCandidate> candidates,
            ArrayDeque<SearchCandidate> pending,
            SearchCandidate candidate
    ) {

        if (candidate.title() == null
                || candidate.title().isBlank()) {
            return;
        }

        if (candidates.size() >= MAX_SEARCH_CANDIDATES) {
            return;
        }

        var normalized = new SearchCandidate(
                candidate.title().strip(),
                candidate.year()
        );

        if (candidates.add(normalized)) {
            pending.addLast(normalized);
        }
    }

    // --------------------------------------------------
    // Generic cleaning strategies
    // --------------------------------------------------

    private String cleanPotentialReleasePrefix(
            String title
    ) {

        return POTENTIAL_RELEASE_PREFIX
                .matcher(title.strip())
                .replaceFirst("")
                .strip();
    }

    private String cleanTechnicalTags(String title) {

        return TECHNICAL_TAGS.matcher(title)
                .replaceFirst("")
                .strip();
    }

    private String cleanReadNfo(String title) {

        return READ_NFO.matcher(title)
                .replaceAll(" ")
                .replaceAll("\\s+", " ")
                .replaceAll(
                        "^[\\s._-]+|[\\s._-]+$",
                        ""
                )
                .strip();
    }

    private String cleanResolution(String title) {

        return RESOLUTION_SUFFIX.matcher(title.strip())
                .replaceFirst("")
                .strip();
    }

    private String normalizeSeparators(String title) {

        return title
                .replaceAll("[._]+", " ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private String separateLettersAndNumbers(
            String title
    ) {

        return LETTER_NUMBER_BOUNDARY.matcher(title)
                .replaceAll(" ")
                .replaceAll("\\s+", " ")
                .strip();
    }

    private String removeAccents(String title) {

        return Normalizer.normalize(
                        title,
                        Normalizer.Form.NFD
                )
                .replaceAll("\\p{M}+", "");
    }

    private SearchCandidate extractSearchYear(
            SearchCandidate candidate
    ) {

        var matcher = SEARCH_YEAR.matcher(
                candidate.title()
        );

        if (!matcher.find()) {
            return candidate;
        }

        int extractedYear = Integer.parseInt(
                matcher.group(1)
        );

        if (extractedYear < 1900
                || extractedYear
                > Year.now().getValue() + 2) {

            return candidate;
        }

        if (candidate.year() != null
                && candidate.year() != extractedYear) {

            return candidate;
        }

        var cleanedTitle = candidate.title()
                .substring(0, matcher.start())
                .strip();

        if (cleanedTitle.isBlank()) {
            return candidate;
        }

        return new SearchCandidate(
                cleanedTitle,
                candidate.year() != null
                        ? candidate.year()
                        : extractedYear
        );
    }

    // --------------------------------------------------
    // Individual TMDB search
    // --------------------------------------------------

    private Optional<TmdbMovie> findMovieInternal(
            SearchCandidate candidate,
            String language,
            Map<Long, TmdbMovie> movieCache
    ) throws IOException, InterruptedException {

        var query = URLEncoder.encode(
                candidate.title(),
                StandardCharsets.UTF_8
        );

        var url = API_URL
                + "/search/movie?query=" + query
                + "&include_adult=false"
                + "&language=" + language;

        var results = getJson(url).path("results");

        if (!results.isArray() || results.isEmpty()) {
            return Optional.empty();
        }

        JsonNode bestMatch = null;

        double bestScore = Double.NEGATIVE_INFINITY;

        var normalizedTitle = normalize(
                candidate.title()
        );

        for (var movie : results) {

            if (movie.path("id").asLong() <= 0) {
                continue;
            }

            double score = scoreMovie(
                    movie,
                    normalizedTitle,
                    candidate.year()
            );

            if (!Double.isFinite(score)) {
                continue;
            }

            if (bestMatch == null || score > bestScore) {

                bestMatch = movie;
                bestScore = score;
            }
        }

        if (bestMatch == null) {

            System.out.printf(
                    "[TMDB] No sufficiently reliable "
                            + "match for \"%s\"%n",
                    candidate.title()
            );

            return Optional.empty();
        }

        long tmdbId = bestMatch.path("id").asLong();

        System.out.printf(
                "[TMDB] Best match: \"%s\" "
                        + "(%d), score=%.2f%n",
                bestMatch.path("title").asText(),
                tmdbId,
                bestScore
        );

        var cached = movieCache.get(tmdbId);

        if (cached != null) {
            return Optional.of(cached);
        }

        var movie = getMovie(tmdbId);

        movieCache.put(tmdbId, movie);

        return Optional.of(movie);
    }

    // --------------------------------------------------
    // Match confidence
    // --------------------------------------------------

    private double scoreMovie(
            JsonNode movie,
            String normalizedTitle,
            Integer year
    ) {

        var movieTitle = normalize(
                movie.path("title").asText()
        );

        var originalTitle = normalize(
                movie.path("original_title").asText()
        );

        double similarity = Math.max(
                titleSimilarity(
                        normalizedTitle,
                        movieTitle
                ),
                titleSimilarity(
                        normalizedTitle,
                        originalTitle
                )
        );

        if (normalizedTitle.length() <= 4
                && similarity < 1.0) {

            return Double.NEGATIVE_INFINITY;
        }

        if (similarity < MIN_TITLE_SIMILARITY) {
            return Double.NEGATIVE_INFINITY;
        }

        double score = similarity * 100.0;

        var releaseDate =
                movie.path("release_date").asText();

        if (year != null && releaseDate.length() >= 4) {

            try {

                int releaseYear = Integer.parseInt(
                        releaseDate.substring(0, 4)
                );

                int difference = Math.abs(
                        year - releaseYear
                );

                if (difference > 2) {
                    return Double.NEGATIVE_INFINITY;
                }

                score += switch (difference) {
                    case 0 -> 80;
                    case 1 -> 40;
                    case 2 -> 10;
                    default -> 0;
                };

            } catch (NumberFormatException ignored) {
                // Invalid release year.
            }
        }

        if (movie.path("poster_path").isTextual()) {
            score += 5;
        }

        return score;
    }

    private String normalize(String title) {

        return removeAccents(title)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private double titleSimilarity(
            String first,
            String second
    ) {

        if (first.isEmpty() || second.isEmpty()) {
            return 0.0;
        }

        if (first.equals(second)) {
            return 1.0;
        }

        int maximumLength = Math.max(
                first.length(),
                second.length()
        );

        return 1.0
                - (double) levenshteinDistance(
                        first, second
                ) / maximumLength;
    }

    private int levenshteinDistance(
            String first,
            String second
    ) {

        int[] previous = new int[second.length() + 1];
        int[] current = new int[second.length() + 1];

        for (int j = 0; j <= second.length(); j++) {
            previous[j] = j;
        }

        for (int i = 1; i <= first.length(); i++) {

            current[0] = i;

            for (int j = 1; j <= second.length(); j++) {

                int cost =
                        first.charAt(i - 1)
                                == second.charAt(j - 1)
                                ? 0
                                : 1;

                current[j] = Math.min(
                        Math.min(
                                current[j - 1] + 1,
                                previous[j] + 1
                        ),
                        previous[j - 1] + cost
                );
            }

            var swap = previous;
            previous = current;
            current = swap;
        }

        return previous[second.length()];
    }

    // --------------------------------------------------
    // Movie details and Hungarian translation
    // --------------------------------------------------

    public TmdbMovie getMovie(long tmdbId)
            throws IOException, InterruptedException {

        if (tmdbId <= 0) {

            throw new IllegalArgumentException(
                    "Invalid TMDB ID: " + tmdbId
            );
        }

        var json = getJson(
                API_URL + "/movie/" + tmdbId
                        + "?language=en-US"
                        + "&append_to_response=translations"
        );

        var originalLanguage =
                json.path("original_language").asText("");

        var hungarianTitle = findHungarianTitle(json);

        // No language filter: retrieve all posters.
        var images = getJson(
                API_URL + "/movie/" + tmdbId + "/images"
        );

        var selectedPoster = selectPoster(
                images.path("posters"),
                originalLanguage
        );

        String posterPath;

        if (selectedPoster != null) {

            posterPath = selectedPoster
                    .path("file_path")
                    .asText(null);

            System.out.printf(
                    "[TMDB] %s: poster language=%s%n",
                    json.path("title").asText(),
                    selectedPoster.path("iso_639_1")
                            .asText("neutral")
            );

        } else {

            posterPath = json.path("poster_path")
                    .asText(null);
        }

        var posterUrl = posterPath == null
                || posterPath.isBlank()
                ? null
                : IMAGE_URL + posterPath;

        if (hungarianTitle != null) {

            System.out.printf(
                    "[TMDB] Hungarian title: %s%n",
                    hungarianTitle
            );
        }

        return new TmdbMovie(
                json.path("id").asLong(),
                json.path("title").asText(),
                json.path("imdb_id").asText(null),
                posterUrl,
                json.path("overview").asText(null),
                hungarianTitle
        );
    }

    private String findHungarianTitle(JsonNode movie) {

        var translations = movie
                .path("translations")
                .path("translations");

        String fallback = null;

        for (var translation : translations) {

            var language = translation
                    .path("iso_639_1")
                    .asText("");

            if (!"hu".equalsIgnoreCase(language)) {
                continue;
            }

            var title = translation
                    .path("data")
                    .path("title")
                    .asText("");

            if (title.isBlank()) {
                continue;
            }

            var country = translation
                    .path("iso_3166_1")
                    .asText("");

            if ("HU".equalsIgnoreCase(country)) {
                return title.strip();
            }

            if (fallback == null) {
                fallback = title.strip();
            }
        }

        if (fallback != null) {
            return fallback;
        }

        // Hungarian productions may not have
        // a separate Hungarian translation.
        if ("hu".equalsIgnoreCase(
                movie.path("original_language").asText()
        )) {

            var originalTitle = movie
                    .path("original_title")
                    .asText("");

            if (!originalTitle.isBlank()) {
                return originalTitle.strip();
            }
        }

        return null;
    }

    // --------------------------------------------------
    // Poster selection
    // --------------------------------------------------

    public static boolean hasPoster(TmdbMovie movie) {

        return movie.posterUrl() != null
                && !movie.posterUrl().isBlank();
    }

    private JsonNode selectPoster(
            JsonNode posters,
            String originalLanguage
    ) {

        if (!posters.isArray() || posters.isEmpty()) {
            return null;
        }

        var comparator = Comparator
                .comparingInt(
                        (JsonNode poster) ->
                                posterLanguagePriority(
                                        poster,
                                        originalLanguage
                                )
                )
                .thenComparingDouble(
                        poster -> poster.path("vote_average")
                                .asDouble()
                )
                .thenComparingInt(
                        poster -> poster.path("vote_count")
                                .asInt()
                )
                .thenComparingInt(
                        poster -> poster.path("width")
                                .asInt()
                );

        JsonNode bestPoster = null;

        for (var poster : posters) {

            var filePath = poster.path("file_path");

            if (!filePath.isTextual()
                    || filePath.asText().isBlank()) {
                continue;
            }

            if (bestPoster == null
                    || comparator.compare(
                            poster,
                            bestPoster
                    ) > 0) {

                bestPoster = poster;
            }
        }

        return bestPoster;
    }

    private int posterLanguagePriority(
            JsonNode poster,
            String originalLanguage
    ) {

        var language = poster.path("iso_639_1")
                .asText("")
                .toLowerCase(Locale.ROOT);

        if ("hu".equals(language)) {
            return 400;
        }

        if ("en".equals(language)) {
            return 300;
        }

        if (!language.isBlank()
                && language.equalsIgnoreCase(
                        originalLanguage
                )) {

            return 200;
        }

        if (language.isBlank()) {
            return 100;
        }

        return 0;
    }

    // --------------------------------------------------
    // Poster cache
    // --------------------------------------------------

    public synchronized Optional<Path> cachePoster(
            TmdbMovie movie
    ) throws IOException, InterruptedException {

        if (!hasPoster(movie)) {
            return Optional.empty();
        }

        Files.createDirectories(POSTER_CACHE);

        var target = getPosterPath(movie.tmdbId());

        var sourceFile = getPosterSourcePath(
                movie.tmdbId()
        );

        boolean sameSource =
                Files.isRegularFile(sourceFile)
                        && Files.readString(sourceFile)
                                .strip()
                                .equals(movie.posterUrl());

        if (sameSource && isCacheValid(target)) {
            return Optional.of(target);
        }

        System.out.printf(
                "[TMDB] Downloading poster: %s (%d)%n",
                movie.displayTitle(),
                movie.tmdbId()
        );

        var request = HttpRequest.newBuilder()
                .uri(URI.create(movie.posterUrl()))
                .timeout(REQUEST_TIMEOUT)
                .GET()
                .build();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.ofByteArray()
        );

        if (response.statusCode() != 200) {

            throw new IOException(
                    "Poster download failed: HTTP "
                            + response.statusCode()
            );
        }

        var tempImage = Files.createTempFile(
                POSTER_CACHE,
                "poster-",
                ".tmp"
        );

        Path tempSource = null;

        try {

            Files.write(tempImage, response.body());

            var image = ImageIO.read(tempImage.toFile());

            if (image == null) {

                throw new IOException(
                        "Invalid poster image: "
                                + movie.tmdbId()
                );
            }

            var rgbImage = new BufferedImage(
                    image.getWidth(),
                    image.getHeight(),
                    BufferedImage.TYPE_INT_RGB
            );

            var graphics = rgbImage.createGraphics();

            try {

                graphics.drawImage(image, 0, 0, null);

            } finally {

                graphics.dispose();
            }

            if (!ImageIO.write(
                    rgbImage,
                    "jpg",
                    tempImage.toFile()
            )) {

                throw new IOException(
                        "Cannot encode poster as JPEG"
                );
            }

            tempSource = Files.createTempFile(
                    POSTER_CACHE,
                    "source-",
                    ".tmp"
            );

            Files.writeString(
                    tempSource,
                    movie.posterUrl()
            );

            Files.deleteIfExists(sourceFile);

            moveReplacing(tempImage, target);
            moveReplacing(tempSource, sourceFile);

            return Optional.of(target);

        } finally {

            Files.deleteIfExists(tempImage);

            if (tempSource != null) {
                Files.deleteIfExists(tempSource);
            }
        }
    }

    private static void moveReplacing(
            Path source,
            Path target
    ) throws IOException {

        try {

            Files.move(
                    source,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
            );

        } catch (AtomicMoveNotSupportedException e) {

            Files.move(
                    source,
                    target,
                    StandardCopyOption.REPLACE_EXISTING
            );
        }
    }

    public static Path getPosterPath(long tmdbId) {

        return POSTER_CACHE.resolve(tmdbId + ".jpg");
    }

    private static Path getPosterSourcePath(long tmdbId) {

        return POSTER_CACHE.resolve(tmdbId + ".url");
    }

    public static Optional<Path> getCachedPoster(
            long tmdbId
    ) {

        var path = getPosterPath(tmdbId);

        return Files.isRegularFile(path)
                ? Optional.of(path)
                : Optional.empty();
    }

    public static Optional<BufferedImage> loadPoster(
            long tmdbId
    ) throws IOException {

        var cached = getCachedPoster(tmdbId);

        if (cached.isEmpty()) {
            return Optional.empty();
        }

        return Optional.ofNullable(
                ImageIO.read(cached.get().toFile())
        );
    }

    public static boolean isCacheValid(Path file)
            throws IOException {

        if (!Files.isRegularFile(file)
                || Files.size(file) == 0) {

            return false;
        }

        var modified = Files.getLastModifiedTime(file)
                .toInstant();

        return modified.isAfter(
                Instant.now().minus(CACHE_LIFETIME)
        );
    }

    // --------------------------------------------------
    // HTTP / JSON
    // --------------------------------------------------

    private JsonNode getJson(String url)
            throws IOException, InterruptedException {

        var separator = url.contains("?") ? "&" : "?";

        var authenticatedUrl = url + separator
                + "api_key="
                + URLEncoder.encode(
                        apiKey,
                        StandardCharsets.UTF_8
                );

        var request = HttpRequest.newBuilder()
                .uri(URI.create(authenticatedUrl))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();

        var response = client.send(
                request,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {

            throw new IOException(
                    "TMDB request failed: HTTP "
                            + response.statusCode()
                            + " - "
                            + response.body()
            );
        }

        return mapper.readTree(response.body());
    }

    private record SearchCandidate(
            String title,
            Integer year
    ) {}

    public record TmdbMovie(
            long tmdbId,
            String title,
            String imdbId,
            String posterUrl,
            String description,
            String hungarianTitle
    ) {

        public String displayTitle() {

            return hungarianTitle != null
                    && !hungarianTitle.isBlank()
                    ? hungarianTitle
                    : title;
        }
    }
}
