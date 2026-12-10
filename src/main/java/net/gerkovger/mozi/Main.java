
package net.gerkovger.mozi;

import net.gerkovger.mozi.service.CollectionService;
import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.ui.MovieFrame;

import javax.swing.SwingUtilities;

public class Main {

    public static void main(String[] args)
            throws Exception {

        var collectionService =
                new CollectionService();

        var metaService =
                new MetaService(collectionService);

        SwingUtilities.invokeLater(() -> {

            var frame = new MovieFrame(metaService);

            frame.setVisible(true);
        });
    }
}
