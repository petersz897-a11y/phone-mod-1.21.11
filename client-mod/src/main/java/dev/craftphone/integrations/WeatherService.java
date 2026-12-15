package dev.craftphone.integrations;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Open-Meteo adapter (no API key; https://open-meteo.com). Failures stay inside the Weather app. */
public final class WeatherService {
    public record Place(String name, String country, double lat, double lon) {}
    public record Day(String date, double max, double min, int code) {}
    public record Forecast(Place place, double temp, double wind, int code, List<Day> days, long fetchedAt) {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private WeatherService() {}

    public static CompletableFuture<Forecast> forecast(String city) {
        String geo = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + ExternalLinks.encode(city);
        return get(geo).thenCompose(g -> {
            JsonArray results = g.has("results") ? g.getAsJsonArray("results") : null;
            if (results == null || results.isEmpty()) throw new IllegalArgumentException("Place not found");
            JsonObject r = results.get(0).getAsJsonObject();
            Place p = new Place(r.get("name").getAsString(), r.has("country") ? r.get("country").getAsString() : "",
                    r.get("latitude").getAsDouble(), r.get("longitude").getAsDouble());
            String url = String.format(java.util.Locale.ROOT,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,wind_speed_10m"
                            + "&daily=temperature_2m_max,temperature_2m_min,weather_code&timezone=auto&forecast_days=5", p.lat(), p.lon());
            return get(url).thenApply(f -> parse(p, f));
        });
    }

    private static Forecast parse(Place p, JsonObject f) {
        JsonObject cur = f.getAsJsonObject("current");
        JsonObject d = f.getAsJsonObject("daily");
        List<Day> days = new ArrayList<>();
        JsonArray dates = d.getAsJsonArray("time");
        for (int i = 0; i < dates.size(); i++) {
            days.add(new Day(dates.get(i).getAsString(), d.getAsJsonArray("temperature_2m_max").get(i).getAsDouble(),
                    d.getAsJsonArray("temperature_2m_min").get(i).getAsDouble(), d.getAsJsonArray("weather_code").get(i).getAsInt()));
        }
        return new Forecast(p, cur.get("temperature_2m").getAsDouble(), cur.get("wind_speed_10m").getAsDouble(),
                cur.get("weather_code").getAsInt(), days, System.currentTimeMillis());
    }

    private static CompletableFuture<JsonObject> get(String url) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).header("Accept", "application/json").build();
        return HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            if (res.statusCode() != 200) throw new IllegalStateException("Weather service error " + res.statusCode());
            return JsonParser.parseString(res.body()).getAsJsonObject();
        });
    }

    /** WMO weather interpretation codes, as documented by Open-Meteo. */
    public static String describe(int code) {
        return switch (code) {
            case 0 -> "Clear"; case 1 -> "Mainly clear"; case 2 -> "Partly cloudy"; case 3 -> "Overcast";
            case 45, 48 -> "Fog"; case 51, 53, 55, 56, 57 -> "Drizzle"; case 61, 63, 65, 66, 67 -> "Rain";
            case 71, 73, 75, 77 -> "Snow"; case 80, 81, 82 -> "Showers"; case 85, 86 -> "Snow showers";
            case 95, 96, 99 -> "Thunderstorm"; default -> "Unknown";
        };
    }
}
