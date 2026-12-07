
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.service.Metadata;
import net.gerkovger.mozi.service.PlayerService;
import net.gerkovger.mozi.util.Configuration;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

public class MovieFrame extends JFrame {

    private final MovieGridPanel movieGrid;
    private final PlayerService playerService;

    private boolean playbackActive;

    public MovieFrame(MetaService metaService) {

        super("Mozi");

        playerService = new PlayerService();

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        setLayout(new BorderLayout());

        configureWindow();

        movieGrid = new MovieGridPanel(metaService);

        movieGrid.setMovieClickListener(
                this::movieSelected
        );

        add(movieGrid, BorderLayout.CENTER);

        addWindowListener(new WindowAdapter() {

            @Override
            public void windowOpened(WindowEvent e) {

                movieGrid.restoreKeyboardFocus();
            }

            @Override
            public void windowClosing(WindowEvent e) {

                playerService.stop();
            }
        });

        addWindowFocusListener(new WindowAdapter() {

            @Override
            public void windowGainedFocus(WindowEvent e) {

                movieGrid.restoreKeyboardFocus();
            }
        });
    }

    // --------------------------------------------------
    // Window configuration
    // --------------------------------------------------

    private void configureWindow() {

        boolean kiosk = Configuration.getBoolean(
                "mozi.kiosk",
                false
        );

        if (kiosk) {

            setUndecorated(true);

            setBounds(
                    getGraphicsConfiguration().getBounds()
            );

        } else {

            int width = Configuration.getInt(
                    "mozi.window.width",
                    1200,
                    400,
                    10000
            );

            int height = Configuration.getInt(
                    "mozi.window.height",
                    800,
                    400,
                    10000
            );

            setSize(width, height);

            setMinimumSize(
                    new Dimension(400, 400)
            );

            setLocationRelativeTo(null);
        }
    }

    // --------------------------------------------------
    // Playback
    // --------------------------------------------------

    private void movieSelected(Metadata movie) {

        if (playbackActive || playerService.isPlaying()) {
            return;
        }

        playbackActive = true;

        setVisible(false);

        try {

            playerService.play(movie)
                    .whenComplete((exitCode, error) -> {

                        SwingUtilities.invokeLater(() -> {

                            playbackActive = false;

                            restoreWindow();

                            if (error != null) {

                                showPlaybackError(
                                        error.getMessage()
                                );

                            } else if (exitCode != 0) {

                                showPlaybackError(
                                        "MPV exit code: "
                                                + exitCode
                                );
                            }
                        });
                    });

        } catch (Exception e) {

            playbackActive = false;

            restoreWindow();

            showPlaybackError(e.getMessage());
        }
    }

    private void restoreWindow() {

        setVisible(true);

        toFront();

        requestFocus();

        movieGrid.restoreKeyboardFocus();
    }

    private void showPlaybackError(String message) {

        JOptionPane.showMessageDialog(
                this,
                message,
                "Playback error",
                JOptionPane.ERROR_MESSAGE
        );

        movieGrid.restoreKeyboardFocus();
    }
}
