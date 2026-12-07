package net.gerkovger.mozi;

import net.gerkovger.mozi.service.TmdbService;

import java.io.IOException;

public class TryTMDBService {

    static void main() throws IOException, InterruptedException {
        var tmdb = new TmdbService();

        var result = tmdb.findMovie("Narnia", null);

        if (result.isPresent()) {
            var movie = result.get();

            System.out.println(movie);

            var poster = tmdb.cachePoster(movie);

            poster.ifPresent(System.out::println);
        }
    }

}
