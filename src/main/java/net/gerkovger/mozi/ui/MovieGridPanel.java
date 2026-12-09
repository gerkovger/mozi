
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.service.Metadata;
import net.gerkovger.mozi.service.MovieCollection;
import net.gerkovger.mozi.util.Configuration;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

public class MovieGridPanel extends JPanel {

    // --------------------------------------------------
    // Configuration
    // --------------------------------------------------

    private static final int POSTER_WIDTH =
            Configuration.getInt(
                    "mozi.poster.width", 160, 32, 2000
            );

    private static final int POSTER_HEIGHT =
            Configuration.getInt(
                    "mozi.poster.height", 240, 32, 3000
            );

    private static final int CARD_WIDTH =
            POSTER_WIDTH + 20;

    private static final int CARD_HEIGHT =
            POSTER_HEIGHT + 70;

    private static final int GAP =
            Configuration.getInt(
                    "mozi.grid.gap", 16, 0, 500
            );

    private static final int MARGIN_TOP =
            Configuration.getInt(
                    "mozi.margin.top", 0, 0, 2000
            );

    private static final int MARGIN_BOTTOM =
            Configuration.getInt(
                    "mozi.margin.bottom", 0, 0, 2000
            );

    private static final int MARGIN_LEFT =
            Configuration.getInt(
                    "mozi.margin.left", 40, 0, 2000
            );

    private static final int MARGIN_RIGHT =
            Configuration.getInt(
                    "mozi.margin.right", 40, 0, 2000
            );

    private static final Color BACKGROUND =
            Configuration.getColor(
                    "mozi.grid.background", "#181818"
            );

    private static final Color CARD_BACKGROUND =
            Configuration.getColor(
                    "mozi.card.background", "#242424"
            );

    private static final Color POSTER_BACKGROUND =
            Configuration.getColor(
                    "mozi.poster.background", "#303030"
            );

    private static final Color SELECTED_BACKGROUND =
            Configuration.getColor(
                    "mozi.selection.background", "#41371E"
            );

    private static final Color SELECTION_COLOR =
            Configuration.getColor(
                    "mozi.selection.color", "#FFC83C"
            );

    private static final Border NORMAL_BORDER =
            BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            CARD_BACKGROUND, 4
                    ),
                    new EmptyBorder(6, 6, 4, 6)
            );

    private static final Border SELECTED_BORDER =
            BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(
                            SELECTION_COLOR, 4
                    ),
                    new EmptyBorder(6, 6, 4, 6)
            );

    // --------------------------------------------------
    // Fields
    // --------------------------------------------------

    private final MetaService metaService;

    private final MovieCollection collection;

    private final JPanel grid;

    private final JScrollPane scrollPane;

    private final GridLayout gridLayout;

    private final List<MovieCard> cards =
            new ArrayList<>();

    private Consumer<Metadata> movieClickListener =
            movie -> {};

    private SwingWorker<Void, MovieEntry> loader;

    private KeyBindings keyBindings;

    private int selectedIndex = -1;

    private int columns = 1;

    private boolean disposed;

    // --------------------------------------------------
    // Constructors
    // --------------------------------------------------

    public MovieGridPanel(MetaService metaService) {

        this(
                metaService,
                metaService.getCollectionService()
                        .getDefaultCollection(),
                KeyBindings.fromConfiguration()
        );
    }

    public MovieGridPanel(
            MetaService metaService,
            KeyBindings keyBindings
    ) {

        this(
                metaService,
                metaService.getCollectionService()
                        .getDefaultCollection(),
                keyBindings
        );
    }

    public MovieGridPanel(
            MetaService metaService,
            MovieCollection collection
    ) {

        this(
                metaService,
                collection,
                KeyBindings.fromConfiguration()
        );
    }

    public MovieGridPanel(
            MetaService metaService,
            MovieCollection collection,
            KeyBindings keyBindings
    ) {

        this.metaService =
                Objects.requireNonNull(metaService);

        this.collection =
                Objects.requireNonNull(collection);

        setLayout(new BorderLayout());

        setBackground(BACKGROUND);

        setBorder(new EmptyBorder(
                MARGIN_TOP,
                MARGIN_LEFT,
                MARGIN_BOTTOM,
                MARGIN_RIGHT
        ));

        setFocusable(true);

        setFocusTraversalKeysEnabled(false);

        // Movie grid

        gridLayout = new GridLayout(
                0,
                1,
                GAP,
                GAP
        );

        grid = new JPanel(gridLayout);

        grid.setBackground(BACKGROUND);

        grid.setBorder(
                new EmptyBorder(GAP, GAP, GAP, GAP)
        );

        // Scrollable container

        var container = new GridContainer();

        container.setBackground(BACKGROUND);

        container.add(
                grid,
                BorderLayout.NORTH
        );

        // Scroll pane

        scrollPane = new JScrollPane(container);

        scrollPane.setBorder(null);

        scrollPane.setFocusable(false);

        scrollPane.setHorizontalScrollBarPolicy(
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        );

        scrollPane.setVerticalScrollBarPolicy(
                JScrollPane.VERTICAL_SCROLLBAR_NEVER
        );

        scrollPane.getVerticalScrollBar()
                .setUnitIncrement(24);

        scrollPane.getVerticalScrollBar()
                .setFocusable(false);

        scrollPane.getHorizontalScrollBar()
                .setFocusable(false);

        scrollPane.getViewport()
                .setBackground(BACKGROUND);

        add(
                scrollPane,
                BorderLayout.CENTER
        );

        // Responsive column count

        scrollPane.getViewport()
                .addComponentListener(
                        new ComponentAdapter() {

                            @Override
                            public void componentResized(
                                    ComponentEvent e
                            ) {

                                updateColumns();
                            }
                        }
                );

        setKeyBindings(keyBindings);

        reload();
    }

    // --------------------------------------------------
    // Collection access
    // --------------------------------------------------

    public MovieCollection getCollection() {

        return collection;
    }

    // --------------------------------------------------
    // Keyboard configuration
    // --------------------------------------------------

    public void setKeyBindings(
            KeyBindings bindings
    ) {

        this.keyBindings =
                Objects.requireNonNull(bindings);

        getInputMap(
                JComponent.WHEN_FOCUSED
        ).clear();

        getInputMap(
                JComponent.WHEN_IN_FOCUSED_WINDOW
        ).clear();

        bindKey(
                bindings.up(),
                "move-up",
                this::moveUp
        );

        bindKey(
                bindings.down(),
                "move-down",
                this::moveDown
        );

        bindKey(
                bindings.left(),
                "move-left",
                this::moveLeft
        );

        bindKey(
                bindings.right(),
                "move-right",
                this::moveRight
        );

        bindKey(
                bindings.play(),
                "play",
                this::playSelectedMovie
        );
    }

    public KeyBindings getKeyBindings() {

        return keyBindings;
    }

    private void bindKey(
            List<KeyStroke> keys,
            String name,
            Runnable action
    ) {

        var focusedInputMap = getInputMap(
                JComponent.WHEN_FOCUSED
        );

        var windowInputMap = getInputMap(
                JComponent.WHEN_IN_FOCUSED_WINDOW
        );

        for (var key : keys) {

            focusedInputMap.put(key, name);

            windowInputMap.put(key, name);
        }

        getActionMap().put(
                name,
                new AbstractAction() {

                    @Override
                    public void actionPerformed(
                            ActionEvent e
                    ) {

                        if (!disposed && isShowing()) {

                            action.run();
                        }
                    }
                }
        );
    }

    // --------------------------------------------------
    // Grid layout
    // --------------------------------------------------

    private void updateColumns() {

        if (disposed) {
            return;
        }

        int width = scrollPane.getViewport()
                .getExtentSize()
                .width;

        int availableWidth =
                width - GAP * 2;

        int newColumns = Math.max(
                1,
                (availableWidth + GAP)
                        / (CARD_WIDTH + GAP)
        );

        if (newColumns != columns) {

            columns = newColumns;

            gridLayout.setColumns(columns);

            grid.revalidate();

            grid.repaint();

            SwingUtilities.invokeLater(
                    this::scrollToSelected
            );
        }
    }

    // --------------------------------------------------
    // Keyboard navigation
    // --------------------------------------------------

    private void moveLeft() {

        if (selectedIndex > 0) {

            select(selectedIndex - 1);
        }
    }

    private void moveRight() {

        if (selectedIndex >= 0
                && selectedIndex < cards.size() - 1) {

            select(selectedIndex + 1);
        }
    }

    private void moveUp() {

        if (selectedIndex < columns) {
            return;
        }

        select(selectedIndex - columns);
    }

    private void moveDown() {

        if (selectedIndex < 0) {
            return;
        }

        int nextIndex =
                selectedIndex + columns;

        if (nextIndex < cards.size()) {

            select(nextIndex);

        } else {

            int currentRow =
                    selectedIndex / columns;

            int lastRow =
                    (cards.size() - 1) / columns;

            if (currentRow < lastRow) {

                select(cards.size() - 1);
            }
        }
    }

    // --------------------------------------------------
    // Movie selection
    // --------------------------------------------------

    private void select(int index) {

        if (disposed
                || index < 0
                || index >= cards.size()) {

            return;
        }

        if (selectedIndex >= 0
                && selectedIndex < cards.size()) {

            cards.get(selectedIndex)
                    .setSelected(false);
        }

        selectedIndex = index;

        cards.get(selectedIndex)
                .setSelected(true);

        scrollToSelected();
    }

    private void scrollToSelected() {

        if (disposed
                || selectedIndex < 0
                || selectedIndex >= cards.size()) {

            return;
        }

        var card = cards.get(selectedIndex);

        var bounds = new Rectangle(
                0,
                0,
                card.getWidth(),
                card.getHeight()
        );

        bounds.grow(
                0,
                GAP / 2
        );

        card.scrollRectToVisible(bounds);
    }

    public void restoreKeyboardFocus() {

        if (disposed || !isShowing()) {
            return;
        }

        requestFocusInWindow();

        SwingUtilities.invokeLater(
                this::scrollToSelected
        );
    }

    public Metadata getSelectedMovie() {

        if (selectedIndex < 0
                || selectedIndex >= cards.size()) {

            return null;
        }

        return cards.get(selectedIndex).movie;
    }

    public void playSelectedMovie() {

        if (disposed || !isShowing()) {
            return;
        }

        var movie = getSelectedMovie();

        if (movie != null) {

            movieClickListener.accept(movie);
        }
    }

    public void setMovieClickListener(
            Consumer<Metadata> listener
    ) {

        movieClickListener = listener != null
                ? listener
                : movie -> {};
    }

    // --------------------------------------------------
    // Movie loading
    // --------------------------------------------------

    public void reload() {

        if (!SwingUtilities.isEventDispatchThread()) {

            SwingUtilities.invokeLater(this::reload);

            return;
        }

        if (disposed) {
            return;
        }

        var previouslySelected =
                getSelectedMovie();

        String selectedPath =
                previouslySelected != null
                        ? previouslySelected.path()
                        : null;

        cancelLoader();

        selectedIndex = -1;

        cards.clear();

        grid.removeAll();

        grid.revalidate();

        grid.repaint();

        scrollPane.getViewport()
                .setViewPosition(new Point(0, 0));

        System.out.printf(
                "[UI] Loading collection: %s%n",
                collection.title()
        );

        loader = new SwingWorker<Void, MovieEntry>() {

            @Override
            protected Void doInBackground()
                    throws Exception {

                // Load only the selected collection.

                var movies = new ArrayList<>(
                        metaService.getCollection(collection)
                );

                // Hungarian alphabetical ordering.

                var collator = Collator.getInstance(
                        Locale.forLanguageTag("hu-HU")
                );

                movies.sort(
                        Comparator.comparing(
                                Metadata::displayTitle,
                                collator
                        )
                );

                System.out.printf(
                        "[UI] Collection %s: %d movies%n",
                        collection.title(),
                        movies.size()
                );

                for (var movie : movies) {

                    if (isCancelled()) {
                        break;
                    }

                    BufferedImage image = null;

                    try {

                        image = metaService.getTitleImage(
                                movie
                        );

                    } catch (IOException e) {

                        System.err.printf(
                                "[UI] Cannot load poster: "
                                        + "%s: %s%n",
                                movie.displayTitle(),
                                e.getMessage()
                        );
                    }

                    if (isCancelled()) {
                        break;
                    }

                    var icon = image != null
                            ? createPosterIcon(image)
                            : null;

                    if (isCancelled()) {
                        break;
                    }

                    publish(
                            new MovieEntry(
                                    movie,
                                    icon
                            )
                    );
                }

                return null;
            }

            @Override
            protected void process(
                    List<MovieEntry> entries
            ) {

                if (disposed
                        || isCancelled()
                        || loader != this) {

                    return;
                }

                for (var entry : entries) {

                    var card = new MovieCard(
                            entry.movie(),
                            entry.icon()
                    );

                    cards.add(card);

                    grid.add(card);
                }

                updateColumns();

                grid.revalidate();

                grid.repaint();

                if (selectedIndex == -1
                        && !cards.isEmpty()) {

                    select(0);
                }
            }

            @Override
            protected void done() {

                if (disposed
                        || isCancelled()
                        || loader != this) {

                    return;
                }

                try {

                    get();

                    // Restore the previous selection
                    // when reloading the same collection.

                    if (selectedPath != null) {

                        for (int i = 0;
                             i < cards.size();
                             i++) {

                            if (selectedPath.equals(
                                    cards.get(i).movie.path()
                            )) {

                                select(i);

                                break;
                            }
                        }
                    }

                    restoreKeyboardFocus();

                    System.out.printf(
                            "[UI] Collection loaded: %s%n",
                            collection.title()
                    );

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();

                } catch (ExecutionException e) {

                    var cause = e.getCause();

                    var message = cause != null
                            ? cause.toString()
                            : e.toString();

                    System.err.printf(
                            "[UI] Cannot load collection: %s%n",
                            message
                    );

                    if (isShowing()) {

                        JOptionPane.showMessageDialog(
                                MovieGridPanel.this,
                                message,
                                "Cannot load collection",
                                JOptionPane.ERROR_MESSAGE
                        );

                        restoreKeyboardFocus();
                    }

                } finally {

                    if (loader == this) {

                        loader = null;
                    }
                }
            }
        };

        loader.execute();
    }

    // --------------------------------------------------
    // Resource management
    // --------------------------------------------------

    private void cancelLoader() {

        var previousLoader = loader;

        loader = null;

        if (previousLoader != null
                && !previousLoader.isDone()) {

            previousLoader.cancel(true);
        }
    }

    public void dispose() {

        if (!SwingUtilities.isEventDispatchThread()) {

            SwingUtilities.invokeLater(this::dispose);

            return;
        }

        if (disposed) {
            return;
        }

        disposed = true;

        cancelLoader();

        selectedIndex = -1;

        movieClickListener = movie -> {};

        cards.clear();

        grid.removeAll();

        getInputMap(
                JComponent.WHEN_FOCUSED
        ).clear();

        getInputMap(
                JComponent.WHEN_IN_FOCUSED_WINDOW
        ).clear();

        getActionMap().clear();

        grid.revalidate();

        grid.repaint();

        System.out.printf(
                "[UI] Collection disposed: %s%n",
                collection.title()
        );
    }

    // --------------------------------------------------
    // Movie card
    // --------------------------------------------------

    private class MovieCard extends JPanel {

        private final Metadata movie;

        private final JLabel title;

        private final JLabel year;

        MovieCard(
                Metadata movie,
                ImageIcon icon
        ) {

            this.movie = movie;

            setLayout(
                    new BorderLayout(0, 6)
            );

            setPreferredSize(
                    new Dimension(
                            CARD_WIDTH,
                            CARD_HEIGHT
                    )
            );

            setOpaque(true);

            setFocusable(false);

            // Poster

            var poster = new JLabel();

            poster.setHorizontalAlignment(
                    SwingConstants.CENTER
            );

            poster.setVerticalAlignment(
                    SwingConstants.CENTER
            );

            poster.setPreferredSize(
                    new Dimension(
                            POSTER_WIDTH,
                            POSTER_HEIGHT
                    )
            );

            poster.setOpaque(true);

            poster.setBackground(
                    POSTER_BACKGROUND
            );

            if (icon != null) {

                poster.setIcon(icon);

            } else {

                poster.setText("Nincs borító");

                poster.setForeground(Color.GRAY);
            }

            add(
                    poster,
                    BorderLayout.CENTER
            );

            // Movie information

            var information = new JPanel(
                    new BorderLayout(0, 2)
            );

            information.setOpaque(false);

            information.setPreferredSize(
                    new Dimension(
                            POSTER_WIDTH,
                            44
                    )
            );

            // Hungarian title, with original title fallback

            title = new JLabel(
                    createTitleHtml(
                            movie.displayTitle()
                    )
            );

            title.setHorizontalAlignment(
                    SwingConstants.CENTER
            );

            title.setVerticalAlignment(
                    SwingConstants.CENTER
            );

            title.setFont(
                    title.getFont().deriveFont(
                            Font.BOLD,
                            13f
                    )
            );

            information.add(
                    title,
                    BorderLayout.CENTER
            );

            // Release year

            year = new JLabel(
                    movie.year() != null
                            ? movie.year().toString()
                            : " "
            );

            year.setHorizontalAlignment(
                    SwingConstants.CENTER
            );

            year.setFont(
                    year.getFont().deriveFont(11f)
            );

            information.add(
                    year,
                    BorderLayout.SOUTH
            );

            add(
                    information,
                    BorderLayout.SOUTH
            );

            getAccessibleContext()
                    .setAccessibleName(
                            movie.displayTitle()
                    );

            setSelected(false);
        }

        void setSelected(boolean selected) {

            setBorder(
                    selected
                            ? SELECTED_BORDER
                            : NORMAL_BORDER
            );

            setBackground(
                    selected
                            ? SELECTED_BACKGROUND
                            : CARD_BACKGROUND
            );

            title.setForeground(
                    selected
                            ? SELECTION_COLOR
                            : Color.WHITE
            );

            year.setForeground(
                    selected
                            ? SELECTION_COLOR
                            : Color.LIGHT_GRAY
            );

            repaint();
        }
    }

    // --------------------------------------------------
    // Scrollable container
    // --------------------------------------------------

    private static class GridContainer
            extends JPanel implements Scrollable {

        GridContainer() {

            super(new BorderLayout());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {

            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(
                Rectangle visibleRect,
                int orientation,
                int direction
        ) {

            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(
                Rectangle visibleRect,
                int orientation,
                int direction
        ) {

            return Math.max(
                    24,
                    visibleRect.height - 24
            );
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {

            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {

            return false;
        }
    }

    // --------------------------------------------------
    // Image scaling
    // --------------------------------------------------

    private ImageIcon createPosterIcon(
            BufferedImage original
    ) {

        double scale = Math.min(
                (double) POSTER_WIDTH
                        / original.getWidth(),

                (double) POSTER_HEIGHT
                        / original.getHeight()
        );

        int width = Math.max(
                1,
                (int) Math.round(
                        original.getWidth() * scale
                )
        );

        int height = Math.max(
                1,
                (int) Math.round(
                        original.getHeight() * scale
                )
        );

        var scaled = new BufferedImage(
                width,
                height,
                BufferedImage.TYPE_INT_ARGB
        );

        var graphics = scaled.createGraphics();

        try {

            graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BICUBIC
            );

            graphics.setRenderingHint(
                    RenderingHints.KEY_RENDERING,
                    RenderingHints.VALUE_RENDER_QUALITY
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

        return new ImageIcon(scaled);
    }

    // --------------------------------------------------
    // HTML title formatting
    // --------------------------------------------------

    private String createTitleHtml(String title) {

        int titleWidth = Math.max(
                12,
                POSTER_WIDTH - 20
        );

        return "<html>"
                + "<div style='text-align:center;width:"
                + titleWidth
                + "px;'>"
                + escapeHtml(title)
                + "</div>"
                + "</html>";
    }

    private String escapeHtml(String text) {

        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    // --------------------------------------------------
    // Background loader entry
    // --------------------------------------------------

    private record MovieEntry(
            Metadata movie,
            ImageIcon icon
    ) {}
}
