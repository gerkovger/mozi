
package net.gerkovger.mozi.service;

import net.gerkovger.mozi.data.Metadata;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

public class PlayerService {

    private Process playerProcess;

    public synchronized CompletableFuture<Integer> play(
            Metadata movie
    ) throws IOException {

        if (isPlaying()) {

            throw new IllegalStateException(
                    "A movie is already playing"
            );
        }

        var path = Path.of(movie.path());

        if (!Files.isRegularFile(path)) {

            throw new IOException(
                    "Movie file not found: " + path
            );
        }

        var processBuilder = new ProcessBuilder(
                "mpv",
                "--fullscreen",
                "--hwdec=auto",
                "--no-terminal",
                "--keep-open=no",
                "--force-window=yes",
                "--",
                path.toAbsolutePath().toString()
        );

        processBuilder.redirectOutput(
                ProcessBuilder.Redirect.INHERIT
        );

        processBuilder.redirectError(
                ProcessBuilder.Redirect.INHERIT
        );

        System.out.printf(
                "[PLAYER] Starting: %s%n",
                movie.displayTitle()
        );

        playerProcess = processBuilder.start();

        var process = playerProcess;

        return process.onExit().thenApply(exited -> {

            int exitCode = exited.exitValue();

            synchronized (this) {

                if (playerProcess == process) {
                    playerProcess = null;
                }
            }

            System.out.printf(
                    "[PLAYER] Finished: %s, exit code=%d%n",
                    movie.displayTitle(),
                    exitCode
            );

            return exitCode;
        });
    }

    public synchronized boolean isPlaying() {

        return playerProcess != null
                && playerProcess.isAlive();
    }

    public synchronized void stop() {

        if (isPlaying()) {
            playerProcess.destroy();
        }
    }
}
