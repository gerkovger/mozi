
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.service.Metadata;
import net.gerkovger.mozi.service.MovieCollection;
import net.gerkovger.mozi.service.PlayerService;
import net.gerkovger.mozi.util.Configuration;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Objects;

public class MovieFrame extends JFrame {

    private static final String COLLECTION_SCREEN =
            "collections";

    private static final String MOVIE_SCREEN =
            "movies";

    private final MetaService metaService;
    private final PlayerService playerService;

    private final CardLayout cardLayout;
    private final JPanel content;

    private final CollectionGridPanel collectionGrid;

    private MovieGridPanel movieGrid;
    private MovieCollection selectedCollection;

    private boolean playbackActive;

    // --------------------------------------------------
    // Constructor
    // --------------------------------------------------

    public MovieFrame(MetaService metaService) {

        super("Mozi");

        this.metaService =
                Objects.requireNonNull(metaService);

        this.playerService = new PlayerService();

        setDefaultCloseOperation(
                JFrame.EXIT_ON_CLOSE
        );

        configureWindow();

        cardLayout = new CardLayout();

        content = new JPanel(cardLayout);

        content.setBackground(
                Configuration.getColor(
                        "mozi.grid.background",
                        "#181818"
                )
        );

        setContentPane(content);

        collectionGrid = new CollectionGridPanel(
                metaService
        );

        collectionGrid.setCollectionListener(
                this::collectionSelected
        );

        content.add(
                collectionGrid,
                COLLECTION_SCREEN
        );

        configureKeyboard();
        configureWindowListeners();

        showCollections();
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
                    getGraphicsConfiguration()
                            .getBounds()
            );

        } else {

            int width = Configuration.getInt(
                    "mozi.window.width",
                    1200, 400, 10000
            );

            int height = Configuration.getInt(
                    "mozi.window.height",
                    800, 400, 10000
            );

            setSize(width, height);

            setMinimumSize(
                    new Dimension(400, 400)
            );

            setLocationRelativeTo(null);
        }
    }

    private void configureWindowListeners() {

        addWindowListener(new WindowAdapter() {

            @Override
            public void windowOpened(WindowEvent e) {

                restoreKeyboardFocus();
            }

            @Override
            public void windowClosing(WindowEvent e) {

                if (movieGrid != null) {

                    movieGrid.dispose();
                }

                playerService.stop();
            }
        });

        addWindowFocusListener(new WindowAdapter() {

            @Override
            public void windowGainedFocus(WindowEvent e) {

                restoreKeyboardFocus();
            }
        });
    }

    // --------------------------------------------------
    // Keyboard configuration
    // --------------------------------------------------

    private void configureKeyboard() {

        var configuredKeys = Configuration.getString(
                "mozi.key.back",
                "ESCAPE"
        );

        var inputMap = getRootPane().getInputMap(
                JComponent.WHEN_IN_FOCUSED_WINDOW
        );

        var actionMap = getRootPane().getActionMap();

        for (var value : configuredKeys.split(",")) {

            var keyName = value.strip();

            if (keyName.isEmpty()) {
                continue;
            }

            var key = KeyStroke.getKeyStroke(keyName);

            if (key == null) {

                throw new IllegalArgumentException(
                        "Invalid back key: " + keyName
                );
            }

            inputMap.put(
                    key,
                    "back-to-collections"
            );
        }

        actionMap.put(
                "back-to-collections",
                new AbstractAction() {

                    @Override
                    public void actionPerformed(
                            ActionEvent e
                    ) {

                        if (!playbackActive
                                && selectedCollection != null) {

                            showCollections();
                        }
                    }
                }
        );
    }

    // --------------------------------------------------
    // Screen navigation
    // --------------------------------------------------

    private void collectionSelected(
            MovieCollection collection
    ) {

        if (playbackActive) {
            return;
        }

        System.out.printf(
                "[UI] Opening collection: %s%n",
                collection.title()
        );

        if (movieGrid != null) {

            movieGrid.dispose();

            content.remove(movieGrid);
        }

        selectedCollection = collection;

        movieGrid = new MovieGridPanel(
                metaService,
                collection
        );

        movieGrid.setMovieClickListener(
                this::movieSelected
        );

        content.add(
                movieGrid,
                MOVIE_SCREEN
        );

        setTitle(
                "Mozi - " + collection.title()
        );

        cardLayout.show(
                content,
                MOVIE_SCREEN
        );

        content.revalidate();
        content.repaint();

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void showCollections() {

        selectedCollection = null;

        cardLayout.show(
                content,
                COLLECTION_SCREEN
        );

        if (movieGrid != null) {

            movieGrid.dispose();

            content.remove(movieGrid);

            movieGrid = null;
        }

        setTitle("Mozi");

        content.revalidate();
        content.repaint();

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void restoreKeyboardFocus() {

        if (playbackActive || !isShowing()) {
            return;
        }

        if (selectedCollection != null
                && movieGrid != null) {

            movieGrid.restoreKeyboardFocus();

        } else {

            collectionGrid.restoreKeyboardFocus();
        }
    }

    // --------------------------------------------------
    // Movie playback
    // --------------------------------------------------

    private void movieSelected(Metadata movie) {

        if (playbackActive
                || playerService.isPlaying()) {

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

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void showPlaybackError(String message) {

        JOptionPane.showMessageDialog(
                this,
                message,
                "Playback error",
                JOptionPane.ERROR_MESSAGE
        );

        restoreKeyboardFocus();
    }
}
