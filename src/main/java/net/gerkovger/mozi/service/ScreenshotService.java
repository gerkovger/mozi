
package net.gerkovger.mozi.service;

import net.gerkovger.mozi.data.Metadata;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

public class ScreenshotService {

    private static final Path CACHE_DIRECTORY = Path.of(
            System.getProperty("user.home"),
            ".mozi",
            "screenshots"
    );

    private static final int POSTER_WIDTH = 500;
    private static final int POSTER_HEIGHT = 750;

    private static final int MAX_ATTEMPTS = 3;
    private static final int TIMEOUT_SECONDS = 30;

    public Optional<Path> getCachedPoster(Metadata movie) {

        var path = getPosterPath(movie);

        return Files.isRegularFile(path)
                ? Optional.of(path)
                : Optional.empty();
    }

    public synchronized Optional<Path> generatePoster(
            Metadata movie
    ) throws IOException, InterruptedException {

        var cached = getCachedPoster(movie);

        if (cached.isPresent()) {
            return cached;
        }

        if (movie.runningTime() <= 0) {
            return Optional.empty();
        }

        var moviePath = Path.of(movie.path());

        if (!Files.isRegularFile(moviePath)) {
            return Optional.empty();
        }

        Files.createDirectories(CACHE_DIRECTORY);

        var target = getPosterPath(movie);

        for (int attempt = 0;
             attempt < MAX_ATTEMPTS;
             attempt++) {

            long position = randomPosition(movie);

            System.out.printf(
                    "[SCREENSHOT] %s at %d seconds%n",
                    movie.displayTitle(),
                    position
            );

            var temporary = Files.createTempFile(
                    CACHE_DIRECTORY,
                    "screenshot-",
                    ".jpg"
            );

            try {

                if (extractFrame(
                        moviePath,
                        position,
                        temporary
                )) {

                    Files.move(
                            temporary,
                            target,
                            StandardCopyOption.REPLACE_EXISTING
                    );

                    return Optional.of(target);
                }

            } finally {

                Files.deleteIfExists(temporary);
            }
        }

        return Optional.empty();
    }

    private long randomPosition(Metadata movie) {

        return (long) (
                movie.runningTime()
                * ThreadLocalRandom.current()
                        .nextDouble(0.2, 0.8)
        );
    }

    private boolean extractFrame(
            Path movie,
            long position,
            Path output
    ) throws IOException, InterruptedException {

        var filter = String.format(
                "scale=%d:%d:"
                        + "force_original_aspect_ratio=increase,"
                        + "crop=%d:%d,setsar=1",
                POSTER_WIDTH,
                POSTER_HEIGHT,
                POSTER_WIDTH,
                POSTER_HEIGHT
        );

        var process = new ProcessBuilder(
                "ffmpeg",
                "-hide_banner",
                "-loglevel", "error",
                "-nostdin",
                "-ss", Long.toString(position),
                "-i", movie.toAbsolutePath().toString(),
                "-map", "0:V:0",
                "-frames:v", "1",
                "-vf", filter,
                "-an",
                "-sn",
                "-q:v", "2",
                "-y",
                output.toAbsolutePath().toString()
        )
                .redirectOutput(
                        ProcessBuilder.Redirect.DISCARD
                )
                .redirectError(
                        ProcessBuilder.Redirect.INHERIT
                )
                .start();

        try {

            if (!process.waitFor(
                    TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            )) {

                System.err.println(
                        "[SCREENSHOT] FFmpeg timeout: " + movie
                );

                return false;
            }

            if (process.exitValue() != 0) {
                return false;
            }

            if (!Files.isRegularFile(output)
                    || Files.size(output) == 0) {
                return false;
            }

            var image = ImageIO.read(output.toFile());

            return image != null
                    && image.getWidth() == POSTER_WIDTH
                    && image.getHeight() == POSTER_HEIGHT;

        } finally {

            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private Path getPosterPath(Metadata movie) {

        var identity = movie.path()
                + "\n" + movie.fileSize()
                + "\n" + movie.lastModified();

        return CACHE_DIRECTORY.resolve(
                sha256(identity) + ".jpg"
        );
    }

    private String sha256(String value) {

        try {

            var digest = MessageDigest.getInstance("SHA-256");

            return HexFormat.of().formatHex(
                    digest.digest(
                            value.getBytes(
                                    StandardCharsets.UTF_8
                            )
                    )
            );

        } catch (NoSuchAlgorithmException e) {

            throw new IllegalStateException(e);
        }
    }
}
