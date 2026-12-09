
package net.gerkovger.mozi;

import net.gerkovger.mozi.service.CollectionService;
import net.gerkovger.mozi.service.MetaService;

import java.io.IOException;
import java.sql.SQLException;

public class CollectionRefresher {

    static void main()
            throws SQLException, IOException, InterruptedException {

        var collectionService = new CollectionService();
        var metaService = new MetaService(collectionService);

        // Refresh all configured collections
        for (var collection : collectionService.getCollections()) {

            metaService.refreshCollection(collection);
        }

        // Refresh manually supplied Hungarian titles and posters
        metaService.refreshLocalMetadata();

        // Refresh TMDB metadata and generate missing posters
        metaService.refreshExternalMetadata();
    }
}
