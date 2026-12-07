package net.gerkovger.mozi;

import net.gerkovger.mozi.service.MetaService;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;

public class MoziApplication {

    static void main() throws IOException, SQLException, InterruptedException {
        var service = new MetaService();
        service.refreshCollection(Duration.ofMinutes(20));
        service.refreshExternalMetadata(true);
    }

}
