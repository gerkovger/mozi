
package net.gerkovger.mozi.ui;

import net.gerkovger.mozi.service.MetaService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

public class CollectionGridPanel extends JPanel {

    // --------------------------------------------------
    // Configuration
    // --------------------------------------------------

    private static final int POSTER_WIDTH =
            Configuration.getInt(
                    "mozi.collection.poster.width",
                    240, 32, 2000
            );

    private static final int POSTER_HEIGHT =
            Configuration.getInt(
                    "mozi.collection.poster.height",
                    360, 32, 3000
            );

    private static final int GAP =
            Configuration.getInt(
                    "mozi.collection.grid.gap",
                    24, 0, 500
            );

    private static final int CARD_WIDTH =
            POSTER_WIDTH + 20;

    private static final int CARD_HEIGHT =
            POSTER_HEIGHT + 70;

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

    private static final Color SELECTION_COLOR =
            Configuration.getColor(
                    "mozi.selection.color", "#FFC83C"
            );

    private static final Color SELECTED_BACKGROUND =
            Configuration.getColor(
                    "mozi.selection.background", "#41371E"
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

    private final JPanel grid;
    private final JScrollPane scrollPane;
    private final GridLayout gridLayout;

    private final List<CollectionCard> cards =
            new ArrayList<>();

    private Consumer<MovieCollection> collectionListener =
            collection -> {};

    private SwingWorker<Void, CollectionEntry> loader;

    private KeyBindings keyBindings;

    private int selectedIndex = -1;
    private int columns = 1;

    // --------------------------------------------------
    // Constructors
    // --------------------------------------------------

    public CollectionGridPanel(MetaService metaService) {

        this(
                metaService,
                KeyBindings.fromConfiguration()
        );
    }

    public CollectionGridPanel(
            MetaService metaService,
            KeyBindings keyBindings
    ) {

        this.metaService =
                Objects.requireNonNull(metaService);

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

        gridLayout = new GridLayout(
                0, 1, GAP, GAP
        );

        grid = new JPanel(gridLayout);

        grid.setBackground(BACKGROUND);

        grid.setBorder(
                new EmptyBorder(GAP, GAP, GAP, GAP)
        );

        var container = new GridContainer();

        container.setBackground(BACKGROUND);
        container.add(grid, BorderLayout.NORTH);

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
                .setFocusable(false);

        scrollPane.getHorizontalScrollBar()
                .setFocusable(false);

        scrollPane.getVerticalScrollBar()
                .setUnitIncrement(24);

        scrollPane.getViewport()
                .setBackground(BACKGROUND);

        add(scrollPane, BorderLayout.CENTER);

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
    // Keyboard configuration
    // --------------------------------------------------

    public void setKeyBindings(KeyBindings bindings) {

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
                "open-collection",
                this::openSelectedCollection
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

                        if (isShowing()) {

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

        int width = scrollPane.getViewport()
                .getExtentSize()
                .width;

        int availableWidth = width - GAP * 2;

        int maximumColumns = Math.max(
                1,
                (availableWidth + GAP)
                        / (CARD_WIDTH + GAP)
        );

        int newColumns = Math.max(
                1,
                Math.min(
                        maximumColumns,
                        cards.size()
                )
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
    // Navigation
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

        int nextIndex = selectedIndex + columns;

        if (nextIndex < cards.size()) {

            select(nextIndex);

        } else {

            int currentRow = selectedIndex / columns;

            int lastRow =
                    (cards.size() - 1) / columns;

            if (currentRow < lastRow) {

                select(cards.size() - 1);
            }
        }
    }

    // --------------------------------------------------
    // Selection
    // --------------------------------------------------

    private void select(int index) {

        if (index < 0 || index >= cards.size()) {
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

        if (selectedIndex < 0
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

        bounds.grow(0, GAP / 2);

        card.scrollRectToVisible(bounds);
    }

    public void restoreKeyboardFocus() {

        if (!isShowing()) {
            return;
        }

        requestFocusInWindow();

        SwingUtilities.invokeLater(
                this::scrollToSelected
        );
    }

    public MovieCollection getSelectedCollection() {

        if (selectedIndex < 0
                || selectedIndex >= cards.size()) {

            return null;
        }

        return cards.get(selectedIndex).collection;
    }

    public void openSelectedCollection() {

        var collection = getSelectedCollection();

        if (collection != null) {

            collectionListener.accept(collection);
        }
    }

    public void setCollectionListener(
            Consumer<MovieCollection> listener
    ) {

        collectionListener = listener != null
                ? listener
                : collection -> {};
    }

    // --------------------------------------------------
    // Collection loading
    // --------------------------------------------------

    public void reload() {

        if (!SwingUtilities.isEventDispatchThread()) {

            SwingUtilities.invokeLater(this::reload);

            return;
        }

        var previous = getSelectedCollection();

        String selectedId = previous != null
                ? previous.id()
                : null;

        if (loader != null && !loader.isDone()) {

            loader.cancel(true);
        }

        selectedIndex = -1;

        cards.clear();
        grid.removeAll();

        grid.revalidate();
        grid.repaint();

        loader = new SwingWorker<Void, CollectionEntry>() {

            @Override
            protected Void doInBackground() {

                for (var collection :
                        metaService.getCollections()) {

                    if (isCancelled()) {
                        break;
                    }

                    BufferedImage image = null;

                    long movieCount = -1;

                    try {

                        movieCount =
                                metaService.getCollectionSize(
                                        collection
                                );

                    } catch (Exception e) {

                        System.err.printf(
                                "[COLLECTION] Cannot count movies: "
                                        + "%s: %s%n",
                                collection.title(),
                                e.getMessage()
                        );
                    }

                    try {

                        image = metaService.getCollectionImage(
                                collection
                        );

                    } catch (Exception e) {

                        System.err.printf(
                                "[COLLECTION] Cannot load cover: "
                                        + "%s: %s%n",
                                collection.title(),
                                e.getMessage()
                        );
                    }

                    var icon = image != null
                            ? createPosterIcon(image)
                            : null;

                    publish(new CollectionEntry(
                            collection,
                            icon,
                            movieCount
                    ));
                }

                return null;
            }

            @Override
            protected void process(
                    List<CollectionEntry> entries
            ) {

                if (isCancelled() || loader != this) {
                    return;
                }

                for (var entry : entries) {

                    var card = new CollectionCard(
                            entry.collection(),
                            entry.icon(),
                            entry.movieCount()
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

                if (isCancelled() || loader != this) {
                    return;
                }

                try {

                    get();

                    if (selectedId != null) {

                        for (int i = 0;
                             i < cards.size();
                             i++) {

                            if (selectedId.equals(
                                    cards.get(i).collection.id()
                            )) {

                                select(i);

                                break;
                            }
                        }
                    }

                    restoreKeyboardFocus();

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();

                } catch (ExecutionException e) {

                    JOptionPane.showMessageDialog(
                            CollectionGridPanel.this,
                            e.getCause().getMessage(),
                            "Cannot load collections",
                            JOptionPane.ERROR_MESSAGE
                    );
                }
            }
        };

        loader.execute();
    }

    // --------------------------------------------------
    // Collection card
    // --------------------------------------------------

    private class CollectionCard extends JPanel {

        private final MovieCollection collection;

        private final JLabel title;
        private final JLabel count;

        CollectionCard(
                MovieCollection collection,
                ImageIcon icon,
                long movieCount
        ) {

            this.collection = collection;

            setLayout(new BorderLayout(0, 6));

            setPreferredSize(
                    new Dimension(
                            CARD_WIDTH,
                            CARD_HEIGHT
                    )
            );

            setOpaque(true);
            setFocusable(false);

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
            poster.setBackground(POSTER_BACKGROUND);

            if (icon != null) {

                poster.setIcon(icon);

            } else {

                poster.setText("Nincs borító");
                poster.setForeground(Color.GRAY);
            }

            add(poster, BorderLayout.CENTER);

            var information = new JPanel(
                    new BorderLayout(0, 2)
            );

            information.setOpaque(false);

            information.setPreferredSize(
                    new Dimension(POSTER_WIDTH, 44)
            );

            title = new JLabel(
                    collection.title()
            );

            title.setHorizontalAlignment(
                    SwingConstants.CENTER
            );

            title.setFont(
                    title.getFont().deriveFont(
                            Font.BOLD,
                            16f
                    )
            );

            information.add(
                    title,
                    BorderLayout.CENTER
            );

            count = new JLabel(
                    movieCount >= 0
                            ? movieCount + " film"
                            : " "
            );

            count.setHorizontalAlignment(
                    SwingConstants.CENTER
            );

            count.setFont(
                    count.getFont().deriveFont(12f)
            );

            information.add(
                    count,
                    BorderLayout.SOUTH
            );

            add(information, BorderLayout.SOUTH);

            getAccessibleContext().setAccessibleName(
                    collection.title()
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

            count.setForeground(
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
                (double) POSTER_WIDTH / original.getWidth(),
                (double) POSTER_HEIGHT / original.getHeight()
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

    private record CollectionEntry(
            MovieCollection collection,
            ImageIcon icon,
            long movieCount
    ) {}
}
