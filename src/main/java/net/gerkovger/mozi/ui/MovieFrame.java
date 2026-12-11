package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.data.Metadata;
import net.gerkovger.mozi.data.MovieCollection;
import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.service.PlayerService;
import net.gerkovger.mozi.util.Configuration;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.Objects;

public class MovieFrame extends JFrame {

    private static final String COLLECTIONS = "collections";
    private static final String MOVIES = "movies";
    private static final String SHUTDOWN = "shutdown";

    private static final Color BACKGROUND =
            new Color(0x181818);

    private static final Color CARD_BACKGROUND =
            new Color(0x242424);

    private static final Color SELECTION_BACKGROUND =
            new Color(0x41371E);

    private static final Color SELECTION_COLOR =
            new Color(0xFFC83C);

    private final MetaService metaService;

    private final PlayerService playerService =
            new PlayerService();

    private final CardLayout cardLayout =
            new CardLayout();

    private final JPanel content =
            new JPanel(cardLayout);

    private final CollectionGridPanel collectionGridPanel;

    private MovieGridPanel movieGridPanel;

    private MovieCollection selectedCollection;

    private boolean playbackActive;

    private boolean shutdownConfirmationActive;

    private boolean shutdownInProgress;

    private boolean shutdownSelected;

    private JLabel shutdownYes;

    private JLabel shutdownNo;

    private JLabel shutdownMessage;

    // --------------------------------------------------
    // Constructor
    // --------------------------------------------------

    public MovieFrame(MetaService metaService) {

        super("Mozi");

        this.metaService =
                Objects.requireNonNull(metaService);

        configureWindow();

        content.setBackground(BACKGROUND);

        collectionGridPanel =
                new CollectionGridPanel(metaService);

        collectionGridPanel.setCollectionListener(
                this::collectionSelected
        );

        content.add(
                collectionGridPanel,
                COLLECTIONS
        );

        content.add(
                createShutdownPanel(),
                SHUTDOWN
        );

        setContentPane(content);

        configureKeyboard();

        configureWindowListeners();

        cardLayout.show(content, COLLECTIONS);
    }

    // --------------------------------------------------
    // Window configuration
    // --------------------------------------------------

    private void configureWindow() {

        setDefaultCloseOperation(EXIT_ON_CLOSE);

        boolean kiosk = Configuration.getBoolean(
                "mozi.window.kiosk",
                false
        );

        if (kiosk) {

            setUndecorated(true);

            GraphicsConfiguration configuration =
                    getGraphicsConfiguration();

            setBounds(configuration.getBounds());

        } else {

            int width = Configuration.getInt(
                    "mozi.window.width",
                    1200
            );

            int height = Configuration.getInt(
                    "mozi.window.height",
                    800
            );

            setMinimumSize(
                    new Dimension(400, 400)
            );

            setSize(width, height);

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

                if (movieGridPanel != null) {
                    movieGridPanel.dispose();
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

        bindKeys(
                Configuration.getString(
                        "mozi.key.back",
                        "ESCAPE"
                ),
                "back",
                this::back
        );

        bindKeys(
                Configuration.getString(
                        "mozi.key.shutdown",
                        "SUBTRACT"
                ),
                "shutdown",
                this::requestShutdown
        );
    }

    private void bindKeys(
            String keys,
            String actionName,
            Runnable action
    ) {

        InputMap inputMap =
                getRootPane().getInputMap(
                        JComponent.WHEN_IN_FOCUSED_WINDOW
                );

        ActionMap actionMap =
                getRootPane().getActionMap();

        for (String value : keys.split(",")) {

            String key = value.strip();

            if (key.isEmpty()) {
                continue;
            }

            KeyStroke keyStroke =
                    KeyStroke.getKeyStroke(key);

            if (keyStroke == null) {

                throw new IllegalArgumentException(
                        "Invalid key binding: " + key
                );
            }

            inputMap.put(keyStroke, actionName);
        }

        actionMap.put(
                actionName,
                new AbstractAction() {

                    @Override
                    public void actionPerformed(
                            ActionEvent e
                    ) {

                        action.run();
                    }
                }
        );
    }

    private void back() {

        if (playbackActive || shutdownInProgress) {
            return;
        }

        if (shutdownConfirmationActive) {

            cancelShutdown();

            return;
        }

        if (selectedCollection != null) {

            showCollections();
        }
    }

    // --------------------------------------------------
    // Collection selection
    // --------------------------------------------------

    private void collectionSelected(
            MovieCollection collection
    ) {

        if (playbackActive
                || shutdownConfirmationActive
                || shutdownInProgress) {

            return;
        }

        disposeMovieGrid();

        selectedCollection = collection;

        movieGridPanel = new MovieGridPanel(
                metaService,
                collection
        );

        movieGridPanel.setMovieClickListener(
                this::movieSelected
        );

        content.add(movieGridPanel, MOVIES);

        setTitle(
                "Mozi - " + collection.title()
        );

        cardLayout.show(content, MOVIES);

        content.revalidate();

        content.repaint();

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void showCollections() {

        selectedCollection = null;

        cardLayout.show(content, COLLECTIONS);

        disposeMovieGrid();

        setTitle("Mozi");

        content.revalidate();

        content.repaint();

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void disposeMovieGrid() {

        if (movieGridPanel == null) {
            return;
        }

        movieGridPanel.dispose();

        content.remove(movieGridPanel);

        movieGridPanel = null;
    }

    // --------------------------------------------------
    // Movie playback
    // --------------------------------------------------

    private void movieSelected(Metadata movie) {

        if (playbackActive
                || playerService.isPlaying()
                || shutdownConfirmationActive
                || shutdownInProgress) {

            return;
        }

        playbackActive = true;

        setVisible(false);

        try {

            playerService.play(movie)
                    .whenComplete(
                            (exitCode, error) ->
                                    SwingUtilities.invokeLater(
                                            () -> playbackFinished(
                                                    exitCode,
                                                    error
                                            )
                                    )
                    );

        } catch (Exception e) {

            playbackActive = false;

            restoreWindow();

            showError(
                    "A film lejátszása sikertelen.",
                    e
            );
        }
    }

    private void playbackFinished(
            Integer exitCode,
            Throwable error
    ) {

        playbackActive = false;

        restoreWindow();

        if (error != null) {

            showError(
                    "A film lejátszása sikertelen.",
                    error
            );

        } else if (exitCode != null && exitCode != 0) {

            showError(
                    "A lejátszó hibával állt le: "
                            + exitCode,
                    null
            );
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

    // --------------------------------------------------
    // Shutdown confirmation panel
    // --------------------------------------------------

    private JPanel createShutdownPanel() {

        JPanel panel =
                new JPanel(new GridBagLayout());

        panel.setBackground(BACKGROUND);

        JPanel card = new JPanel();

        card.setLayout(
                new BoxLayout(card, BoxLayout.Y_AXIS)
        );

        card.setBackground(CARD_BACKGROUND);

        card.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(
                                SELECTION_COLOR,
                                3
                        ),
                        new EmptyBorder(
                                35,
                                50,
                                35,
                                50
                        )
                )
        );

        JLabel title = new JLabel("Kikapcsolás");

        title.setFont(
                new Font(
                        Font.SANS_SERIF,
                        Font.BOLD,
                        32
                )
        );

        title.setForeground(SELECTION_COLOR);

        title.setAlignmentX(
                Component.CENTER_ALIGNMENT
        );

        shutdownMessage = new JLabel(
                "Biztosan kikapcsolod a készüléket?"
        );

        shutdownMessage.setFont(
                new Font(
                        Font.SANS_SERIF,
                        Font.PLAIN,
                        20
                )
        );

        shutdownMessage.setForeground(Color.WHITE);

        shutdownMessage.setAlignmentX(
                Component.CENTER_ALIGNMENT
        );

        shutdownYes = createShutdownOption("Igen");

        shutdownNo = createShutdownOption("Nem");

        JPanel options = new JPanel(
                new GridLayout(1, 2, 20, 0)
        );

        options.setOpaque(false);

        options.add(shutdownYes);

        options.add(shutdownNo);

        options.setMaximumSize(
                new Dimension(340, 65)
        );

        options.setAlignmentX(
                Component.CENTER_ALIGNMENT
        );

        JLabel instructions = new JLabel(
                "← →  Kiválasztás     Enter     Backspace"
        );

        instructions.setFont(
                new Font(
                        Font.SANS_SERIF,
                        Font.PLAIN,
                        14
                )
        );

        instructions.setForeground(Color.LIGHT_GRAY);

        instructions.setAlignmentX(
                Component.CENTER_ALIGNMENT
        );

        card.add(title);

        card.add(Box.createVerticalStrut(25));

        card.add(shutdownMessage);

        card.add(Box.createVerticalStrut(30));

        card.add(options);

        card.add(Box.createVerticalStrut(25));

        card.add(instructions);

        panel.add(card);

        panel.setFocusable(true);

        panel.setFocusTraversalKeysEnabled(false);

        configureShutdownKeyboard(panel);

        updateShutdownSelection();

        return panel;
    }

    private JLabel createShutdownOption(String text) {

        JLabel label = new JLabel(
                text,
                SwingConstants.CENTER
        );

        label.setOpaque(true);

        label.setFont(
                new Font(
                        Font.SANS_SERIF,
                        Font.BOLD,
                        24
                )
        );

        label.setPreferredSize(
                new Dimension(160, 65)
        );

        return label;
    }

    // --------------------------------------------------
    // Shutdown keyboard controls
    // --------------------------------------------------

    private void configureShutdownKeyboard(
            JPanel panel
    ) {

        bindShutdownKeys(
                panel,
                Configuration.getString(
                        "mozi.key.left",
                        "LEFT,KP_LEFT,NUMPAD4"
                ),
                "shutdown-yes",
                () -> selectShutdownOption(true)
        );

        bindShutdownKeys(
                panel,
                Configuration.getString(
                        "mozi.key.right",
                        "RIGHT,KP_RIGHT,NUMPAD6"
                ),
                "shutdown-no",
                () -> selectShutdownOption(false)
        );

        bindShutdownKeys(
                panel,
                Configuration.getString(
                        "mozi.key.play",
                        "ENTER"
                ),
                "shutdown-confirm",
                this::confirmShutdown
        );
    }

    private void bindShutdownKeys(
            JPanel panel,
            String keys,
            String actionName,
            Runnable action
    ) {

        InputMap inputMap = panel.getInputMap(
                JComponent.WHEN_FOCUSED
        );

        ActionMap actionMap = panel.getActionMap();

        for (String value : keys.split(",")) {

            String key = value.strip();

            if (key.isEmpty()) {
                continue;
            }

            KeyStroke keyStroke =
                    KeyStroke.getKeyStroke(key);

            if (keyStroke == null) {

                throw new IllegalArgumentException(
                        "Invalid key binding: " + key
                );
            }

            inputMap.put(keyStroke, actionName);
        }

        actionMap.put(
                actionName,
                new AbstractAction() {

                    @Override
                    public void actionPerformed(
                            ActionEvent e
                    ) {

                        if (shutdownConfirmationActive
                                && !shutdownInProgress) {

                            action.run();
                        }
                    }
                }
        );
    }

    // --------------------------------------------------
    // Shutdown selection
    // --------------------------------------------------

    private void requestShutdown() {

        if (playbackActive
                || playerService.isPlaying()
                || selectedCollection != null
                || shutdownConfirmationActive
                || shutdownInProgress) {

            return;
        }

        shutdownConfirmationActive = true;

        // Always select "Nem" initially.
        shutdownSelected = false;

        shutdownMessage.setText(
                "Biztosan kikapcsolod a készüléket?"
        );

        updateShutdownSelection();

        cardLayout.show(content, SHUTDOWN);

        content.revalidate();

        content.repaint();

        SwingUtilities.invokeLater(
                this::restoreKeyboardFocus
        );
    }

    private void selectShutdownOption(
            boolean selected
    ) {

        if (shutdownInProgress) {
            return;
        }

        shutdownSelected = selected;

        updateShutdownSelection();
    }

    private void updateShutdownSelection() {

        updateShutdownOption(
                shutdownYes,
                shutdownSelected
        );

        updateShutdownOption(
                shutdownNo,
                !shutdownSelected
        );
    }

    private void updateShutdownOption(
            JLabel label,
            boolean selected
    ) {

        label.setBackground(
                selected
                        ? SELECTION_BACKGROUND
                        : CARD_BACKGROUND
        );

        label.setForeground(
                selected
                        ? SELECTION_COLOR
                        : Color.WHITE
        );

        label.setBorder(
                BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(
                                selected
                                        ? SELECTION_COLOR
                                        : new Color(0x505050),
                                3
                        ),
                        new EmptyBorder(
                                10,
                                20,
                                10,
                                20
                        )
                )
        );
    }

    private void cancelShutdown() {

        if (shutdownInProgress) {
            return;
        }

        shutdownConfirmationActive = false;

        shutdownSelected = false;

        showCollections();
    }

    private void confirmShutdown() {

        if (!shutdownConfirmationActive
                || shutdownInProgress) {

            return;
        }

        if (!shutdownSelected) {

            cancelShutdown();

            return;
        }

        shutdownSystem();
    }

    // --------------------------------------------------
    // System shutdown
    // --------------------------------------------------

    private void shutdownSystem() {

        shutdownInProgress = true;

        shutdownMessage.setText(
                "Kikapcsolás folyamatban..."
        );

        shutdownYes.setEnabled(false);

        shutdownNo.setEnabled(false);

        SwingWorker<Integer, Void> worker =
                new SwingWorker<>() {

                    @Override
                    protected Integer doInBackground()
                            throws IOException,
                            InterruptedException {

                        Process process =
                                new ProcessBuilder(
                                        "sudo",
                                        "-n",
                                        "/usr/sbin/poweroff"
                                )
                                        .redirectOutput(
                                                ProcessBuilder
                                                        .Redirect
                                                        .INHERIT
                                        )
                                        .redirectError(
                                                ProcessBuilder
                                                        .Redirect
                                                        .INHERIT
                                        )
                                        .start();

                        return process.waitFor();
                    }

                    @Override
                    protected void done() {

                        try {

                            int exitCode = get();

                            if (exitCode != 0) {

                                shutdownFailed(
                                        "A kikapcsolás sikertelen. "
                                                + "Hibakód: "
                                                + exitCode
                                );
                            }

                        } catch (Exception e) {

                            shutdownFailed(
                                    "A kikapcsolás sikertelen: "
                                            + e.getMessage()
                            );
                        }
                    }
                };

        worker.execute();
    }

    private void shutdownFailed(String message) {

        shutdownInProgress = false;

        shutdownSelected = false;

        shutdownYes.setEnabled(true);

        shutdownNo.setEnabled(true);

        shutdownMessage.setText(message);

        updateShutdownSelection();

        restoreKeyboardFocus();
    }

    // --------------------------------------------------
    // Keyboard focus
    // --------------------------------------------------

    private void restoreKeyboardFocus() {

        if (playbackActive
                || shutdownInProgress
                || !isShowing()) {

            return;
        }

        if (shutdownConfirmationActive) {

            for (Component component :
                    content.getComponents()) {

                if (component.isVisible()) {

                    component.requestFocusInWindow();

                    return;
                }
            }

        } else if (movieGridPanel != null
                && selectedCollection != null) {

            movieGridPanel.restoreKeyboardFocus();

        } else {

            collectionGridPanel.restoreKeyboardFocus();
        }
    }

    // --------------------------------------------------
    // Error handling
    // --------------------------------------------------

    private void showError(
            String message,
            Throwable error
    ) {

        if (error != null) {

            error.printStackTrace();

            if (error.getMessage() != null) {

                message += "\n" + error.getMessage();
            }
        }

        JOptionPane.showMessageDialog(
                this,
                message,
                "Mozi",
                JOptionPane.ERROR_MESSAGE
        );

        restoreKeyboardFocus();
    }
}