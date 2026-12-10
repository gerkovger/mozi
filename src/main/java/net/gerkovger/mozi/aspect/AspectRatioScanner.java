package net.gerkovger.mozi.aspect;

import net.gerkovger.mozi.service.CollectionService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class AspectRatioScanner {

    private static final Set<String> MOVIE_EXTENSIONS =
            Set.of("avi", "mp4", "mkv");

    private static final Pattern SAMPLE =
            Pattern.compile(
                    "(?i)(?:^|[.\\s_-])sample(?:$|[.\\s_-])"
            );

    private static final int TIMEOUT_SECONDS = 15;

    private static final String UNKNOWN = "Unknown";

    public static void main(String[] args)
            throws IOException, InterruptedException {

        var collectionService = new CollectionService();

        var statistics = new TreeMap<String, Integer>();

        var scannedFiles = new HashSet<Path>();

        for (var collection :
                collectionService.getCollections()) {

            var root = collection.root();

            System.out.printf(
                    "%n[SCAN] Collection: %s%n",
                    collection.title()
            );

            if (!Files.isDirectory(root)
                    || !Files.isReadable(root)) {

                System.err.printf(
                        "[SCAN] Collection unavailable: %s%n",
                        root
                );

                continue;
            }

            try (var paths = Files.walk(root)) {

                var iterator = paths
                        .filter(AspectRatioScanner::isMovieFile)
                        .iterator();

                while (iterator.hasNext()) {

                    var movie = iterator.next()
                            .toAbsolutePath()
                            .normalize();

                    if (!scannedFiles.add(movie)) {
                        continue;
                    }

                    var aspectRatio = getAspectRatio(movie);

                    statistics.merge(
                            aspectRatio,
                            1,
                            Integer::sum
                    );

                    System.out.printf(
                            "[SCAN] %-10s %s%n",
                            aspectRatio,
                            movie.getFileName()
                    );
                }
            }
        }

        printStatistics(statistics);
    }

    private static String getClosestStandardAspectRatio(
            String aspectRatio
    ) {

        var parts = parseRatio(aspectRatio);

        if (parts == null) {
            return "";
        }

        double ratio = (double) parts[0] / parts[1];

        return STANDARD_ASPECT_RATIOS.stream()
                .min(Comparator.comparingDouble(
                        standard -> Math.abs(
                                standard.ratio() - ratio
                        )
                ))
                .map(StandardAspectRatio::name)
                .orElse("");
    }

    private static boolean isMovieFile(Path file) {

        if (!Files.isRegularFile(file)) {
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

    private static String getAspectRatio(Path movie)
            throws InterruptedException {

        Process process = null;

        try {

            process = new ProcessBuilder(
                    "ffprobe",
                    "-v", "error",
                    "-select_streams", "V:0",
                    "-show_entries",
                    "stream=width,height,sample_aspect_ratio,"
                            + "display_aspect_ratio",
                    "-of",
                    "default=noprint_wrappers=1",
                    movie.toString()
            )
                    .redirectError(
                            ProcessBuilder.Redirect.DISCARD
                    )
                    .start();

            if (!process.waitFor(
                    TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            )) {

                System.err.printf(
                        "[FFPROBE] Timeout: %s%n",
                        movie
                );

                return UNKNOWN;
            }

            if (process.exitValue() != 0) {
                return UNKNOWN;
            }

            var values = new TreeMap<String, String>();

            try (var reader = process.inputReader()) {

                String line;

                while ((line = reader.readLine()) != null) {

                    int separator = line.indexOf('=');

                    if (separator > 0) {

                        values.put(
                                line.substring(0, separator),
                                line.substring(separator + 1)
                        );
                    }
                }
            }

            return resolveAspectRatio(values);

        } catch (IOException | NumberFormatException e) {

            System.err.printf(
                    "[FFPROBE] Failed: %s: %s%n",
                    movie,
                    e.getMessage()
            );

            return UNKNOWN;

        } finally {

            if (process != null && process.isAlive()) {

                process.destroyForcibly();
            }
        }
    }

    private static String resolveAspectRatio(
            Map<String, String> values
    ) {

        // Prefer the display aspect ratio reported by FFprobe.

        var dar = parseRatio(
                values.get("display_aspect_ratio")
        );

        if (dar != null) {

            return normalizeRatio(dar[0], dar[1]);
        }

        // Fall back to video dimensions and pixel aspect ratio.

        long width = Long.parseLong(
                values.getOrDefault("width", "0")
        );

        long height = Long.parseLong(
                values.getOrDefault("height", "0")
        );

        if (width <= 0 || height <= 0) {

            return UNKNOWN;
        }

        var sar = parseRatio(
                values.get("sample_aspect_ratio")
        );

        if (sar != null) {

            width *= sar[0];
            height *= sar[1];
        }

        return normalizeRatio(width, height);
    }

    private static long[] parseRatio(String value) {

        if (value == null || value.isBlank()) {

            return null;
        }

        var parts = value.split(":");

        if (parts.length != 2) {

            return null;
        }

        try {

            long numerator = Long.parseLong(parts[0]);
            long denominator = Long.parseLong(parts[1]);

            if (numerator <= 0 || denominator <= 0) {

                return null;
            }

            return new long[]{
                    numerator,
                    denominator
            };

        } catch (NumberFormatException e) {

            return null;
        }
    }

    private static String normalizeRatio(
            long width,
            long height
    ) {

        if (width <= 0 || height <= 0) {

            return UNKNOWN;
        }

        long divisor = gcd(width, height);

        return (width / divisor)
                + ":"
                + (height / divisor);
    }

    private static long gcd(long a, long b) {

        while (b != 0) {

            long remainder = a % b;

            a = b;
            b = remainder;
        }

        return a;
    }

    private static void printStatistics(
            Map<String, Integer> statistics
    ) {

        int total = statistics.values()
                .stream()
                .mapToInt(Integer::intValue)
                .sum();

        System.out.println("""

            ============================================================
            ASPECT RATIO STATISTICS
            ============================================================""");

        statistics.entrySet()
                .stream()
                .sorted(
                        Map.Entry
                                .<String, Integer>comparingByValue(
                                        Comparator.reverseOrder()
                                )
                                .thenComparing(Map.Entry.comparingByKey())
                )
                .forEach(entry -> {

                    var aspectRatio = entry.getKey();

                    var standard =
                            getClosestStandardAspectRatio(aspectRatio);

                    var approximation = standard.isEmpty()
                            ? ""
                            : "(~" + standard + ")";

                    System.out.printf(
                            "%-14s %-12s - %5d movies (%5.1f%%)%n",
                            aspectRatio,
                            approximation,
                            entry.getValue(),
                            100.0 * entry.getValue() / total
                    );
                });

        System.out.println(
                "------------------------------------------------------------"
        );

        System.out.printf(
                "Total movies: %d%n",
                total
        );

        System.out.println(
                "============================================================"
        );
    }

    private record StandardAspectRatio(
            String name,
            double ratio
    ) {
    }

    private static final List<StandardAspectRatio>
            STANDARD_ASPECT_RATIOS = List.of(

            new StandardAspectRatio("1:1", 1.0),
            new StandardAspectRatio("5:4", 5.0 / 4),
            new StandardAspectRatio("4:3", 4.0 / 3),
//            new StandardAspectRatio("1.37:1", 1.37),
            new StandardAspectRatio("3:2", 3.0 / 2),
            new StandardAspectRatio("16:10", 16.0 / 10),
//            new StandardAspectRatio("1.66:1", 1.66),
            new StandardAspectRatio("16:9", 16.0 / 9),
//            new StandardAspectRatio("1.85:1", 1.85),
            new StandardAspectRatio("2:1", 2.0),0
//            new StandardAspectRatio("19:9", 19.0 / 9),
//            new StandardAspectRatio("2.20:1", 2.20),
//            new StandardAspectRatio("2.35:1", 2.35),
//            new StandardAspectRatio("2.39:1", 2.39),
//            new StandardAspectRatio("2.40:1", 2.40),
//            new StandardAspectRatio("2.55:1", 2.55),
//            new StandardAspectRatio("2.76:1", 2.76)
    );

}