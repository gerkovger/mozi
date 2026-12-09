
package net.gerkovger.mozi;

import net.gerkovger.mozi.data.MetaService;

import java.io.IOException;
import java.sql.SQLException;

public class LocalMetadataRefresher {

    static void main() throws SQLException, IOException {

        var metaService = new MetaService();

        metaService.refreshLocalMetadata();
    }
}
