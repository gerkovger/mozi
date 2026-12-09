
package net.gerkovger.mozi;

import net.gerkovger.mozi.service.MetaService;
import net.gerkovger.mozi.ui.MovieFrame;

import javax.swing.*;

public class ShowGrid {

    public static void main(String[] args)
            throws Exception {

        var metaService = new MetaService();

        SwingUtilities.invokeLater(() -> {

            var frame = new MovieFrame(metaService);

            frame.setUndecorated(true);

            frame.setBounds(
                    frame.getGraphicsConfiguration().getBounds()
            );

            frame.setVisible(true);
        });
    }
}
