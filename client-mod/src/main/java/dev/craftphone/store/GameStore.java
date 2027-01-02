package dev.craftphone.store;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.craftphone.app.AppInfo;
import dev.craftphone.app.AppRegistry;
import dev.craftphone.app.PhoneApp.Category;
import dev.craftphone.apps.StoreGameApp;
import dev.craftphone.os.JsonStore;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.render.PhoneTextures;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

/**
 * The App Store's games: the list and the files come from the project's folder "store" on GitHub, over https, and every file
 * has to match the size and SHA-256 in the list. A game is one web page that runs in the browser's sandbox without access to
 * the Internet (see {@link GameServer}), never Java, and never goes near the mods folder. Client thread only, except the downloads.
 */
public final class GameStore {
    private GameStore() {}

    private static final Logger LOG = LoggerFactory.getLogger("PhoneOS");
    private static final String ADDRESS = System.getProperty("craftphone.storeUrl", "https://raw.githubusercontent.com/petersz897-a11y/phoneOS/main/store/");
    /** What an installed game's app is called: this and the game's id. */
    public static final String APP = "game_";
    private static final int FORMAT = 1, MAX_LIST = 256 << 10, MAX_ICON = 512 << 10, MAX_GAME = 8 << 20, MAX_GAMES = 200;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    public record Game(String id, String name, String tagline, String about, String controls, int colour, int bytes, String sha256, int iconBytes, String iconSha256) {}

    public static final class Installed { public String name, sha256; public int colour; }
    public static final class Data { public Map<String, Installed> games = new LinkedHashMap<>(); /** Games keep their best scores by address, so it should stay the same. */ public int port; }

    private static JsonStore<Data> store;
    private static List<Game> games = List.of();
    private static boolean loading;
    private static String error;
    private static final Map<String, Integer> PERCENT = new ConcurrentHashMap<>();
    private static final Map<String, String> FAILED = new ConcurrentHashMap<>();

    static Data data() { return store.get(); }
    static void save() { store.save(); }

    /** Puts the installed games on the phone. */
    public static void init() {
        store = PhoneOS.get().store("store", Data.class, Data::new);
        data().games.entrySet().removeIf(e -> !validId(e.getKey()) || e.getValue() == null || e.getValue().name == null || e.getValue().name.isBlank() || !Files.isRegularFile(file(e.getKey())));
        data().games.forEach(GameStore::register);
    }

    private static void register(String id, Installed g) {
        AppRegistry.add(new AppInfo(APP + id, g.name, g.name.substring(0, 1), g.colour, Category.ENTERTAINMENT, null, () -> new StoreGameApp(id)));
    }

    // ---- what the store shows ----
    public static List<Game> games() { return games; }
    public static boolean loading() { return loading; }
    /** Why there is no list, or null. */
    public static String error() { return error; }
    public static boolean installed(String id) { return data().games.containsKey(id); }
    public static boolean outdated(Game g) { Installed i = data().games.get(g.id()); return i != null && !g.sha256().equals(i.sha256); }
    /** 0 to 100 while it is downloaded, else -1. */
    public static int percent(String id) { return PERCENT.getOrDefault(id, -1); }
    public static String failure(String id) { return FAILED.get(id); }

    // ---- downloads ----
    public static void refresh() {
        if (loading) return;
        loading = true;
        error = null;
        CompletableFuture.supplyAsync(() -> {
            List<Game> list = parse(new String(fetch("catalogue.json", MAX_LIST, p -> {}), StandardCharsets.UTF_8));
            for (Game g : list) {
                try { icon(g); } catch (RuntimeException e) { LOG.warn("[PhoneOS] No icon for the game {}: {}", g.id(), e.toString()); }
            }
            return list;
        }).whenComplete((list, e) -> MinecraftClient.getInstance().execute(() -> {
            loading = false;
            if (e == null) games = list;
            else { error = message(e); LOG.warn("[PhoneOS] The App Store's list could not be loaded: {}", e.toString()); }
        }));
    }

    private static void icon(Game g) {
        Path to = icon(g.id());
        try { if (Files.isRegularFile(to) && sha256(Files.readAllBytes(to)).equals(g.iconSha256())) return; } catch (IOException e) { LOG.debug("[PhoneOS] Icon is loaded again", e); }
        save(to, checked(fetch(g.id() + ".png", g.iconBytes(), p -> {}), g.iconBytes(), g.iconSha256()));
        MinecraftClient.getInstance().execute(() -> PhoneTextures.forgetIcon(APP + g.id()));
    }

    /** Downloads a game, or its new version, and puts it on the home screen. */
    public static void install(Game g) {
        if (PERCENT.putIfAbsent(g.id(), 0) != null) return;
        FAILED.remove(g.id());
        CompletableFuture.runAsync(() -> save(file(g.id()), checked(fetch(g.id() + ".html", g.bytes(), p -> PERCENT.put(g.id(), p)), g.bytes(), g.sha256())))
                .whenComplete((ok, e) -> MinecraftClient.getInstance().execute(() -> {
                    PERCENT.remove(g.id());
                    if (e != null) { FAILED.put(g.id(), message(e)); LOG.warn("[PhoneOS] The game {} could not be installed: {}", g.id(), e.toString()); return; }
                    PhoneOS.get().closeApp(APP + g.id()); // it may be running in its old version
                    Installed i = new Installed();
                    i.name = g.name();
                    i.sha256 = g.sha256();
                    i.colour = g.colour();
                    data().games.put(g.id(), i);
                    save();
                    register(g.id(), i);
                    LOG.info("[PhoneOS] Installed the game {} ({} bytes)", g.id(), g.bytes());
                }));
    }

    public static void remove(String id) {
        if (!installed(id)) return;
        PhoneOS.get().closeApp(APP + id);
        try { Files.deleteIfExists(file(id)); } catch (IOException e) { LOG.warn("[PhoneOS] The game {} is still in {}: {}", id, file(id), e.toString()); }
        data().games.remove(id);
        save();
        AppRegistry.remove(APP + id);
    }

    private static byte[] fetch(String name, int max, IntConsumer percent) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(ADDRESS + name)).timeout(Duration.ofSeconds(30)).build();
        try {
            HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = res.body()) {
                if (res.statusCode() != 200) throw new IllegalStateException("The store answered with error " + res.statusCode() + ".");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] part = new byte[1 << 13];
                for (int n; (n = in.read(part)) > 0; percent.accept((int) (100L * out.size() / max))) {
                    out.write(part, 0, n);
                    if (out.size() > max) throw new IllegalStateException("The download is larger than announced.");
                }
                return out.toByteArray();
            }
        } catch (IOException e) { throw new IllegalStateException("The store can't be reached. Check your Internet connection.", e); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Stopped.", e); }
    }

    /** First next to its place and then moved, so that a broken-off download never replaces a game. */
    private static void save(Path to, byte[] bytes) {
        try {
            Files.createDirectories(to.getParent());
            Path part = to.resolveSibling(to.getFileName() + ".part");
            Files.write(part, bytes);
            Files.move(part, to, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) { throw new IllegalStateException("It could not be saved on this computer.", e); }
    }

    private static String message(Throwable e) { return e.getCause() instanceof IllegalStateException s ? s.getMessage() : "The store's answer makes no sense."; }

    // ---- rules, unit-tested ----
    /** File names are made from ids, so nothing else may be in them. */
    static boolean validId(String id) { return id != null && id.matches("[a-z][a-z0-9]{1,23}"); }

    static byte[] checked(byte[] bytes, int size, String sha256) {
        if (bytes.length != size || !sha256(bytes).equals(sha256)) throw new IllegalStateException("The download was damaged, so it was thrown away.");
        return bytes;
    }

    static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    /** Entries that break the rules are left out; the others still work. */
    static List<Game> parse(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        if (o.get("format").getAsInt() != FORMAT) throw new IllegalStateException("The store needs a newer PhoneOS.");
        List<Game> out = new ArrayList<>();
        for (JsonElement e : o.getAsJsonArray("games")) {
            try {
                JsonObject g = e.getAsJsonObject();
                Game game = new Game(text(g, "id", 24), text(g, "name", 24), text(g, "tagline", 60), text(g, "about", 600), text(g, "controls", 200),
                        0xFF000000 | Integer.parseInt(text(g, "colour", 7).substring(1), 16), g.get("bytes").getAsInt(), text(g, "sha256", 64), g.get("iconBytes").getAsInt(), text(g, "iconSha256", 64));
                boolean fits = game.bytes() > 0 && game.bytes() <= MAX_GAME && game.iconBytes() > 0 && game.iconBytes() <= MAX_ICON && !game.name().isBlank();
                if (fits && validId(game.id()) && out.size() < MAX_GAMES && out.stream().noneMatch(x -> x.id().equals(game.id()))) out.add(game);
            } catch (RuntimeException bad) { LOG.warn("[PhoneOS] Left out a game of the store: {}", bad.toString()); }
        }
        return List.copyOf(out);
    }

    private static String text(JsonObject g, String key, int max) { String s = g.get(key).getAsString(); return s.length() > max ? s.substring(0, max) : s; }

    private static Path folder() { return PhoneOS.get().dir().resolve("games"); }
    static Path file(String id) { return folder().resolve(id + ".html"); }
    public static Path icon(String id) { return folder().resolve(id + ".png"); }
}
