package dev.craftphone.hold;

import java.util.List;

/**
 * Cosmetic catalogue for the physical phone. Adding a model, case, colour or wallpaper is one line here;
 * settings store ids, and unknown ids fall back to the first entry.
 */
public final class PhoneCosmetics {
    private PhoneCosmetics() {}

    /**
     * Sizes in blocks for the first-person model; third person scales them down. Width and height fit the display's
     * 180:380 aspect plus even bezels. radius: corner radius of the outline. rugged: bumper corners, three lenses.
     */
    public record Model(String id, String name, float width, float height, float depth, float bezel, float radius, boolean rugged) {}

    /**
     * pattern: grayscale texture generated at runtime and tinted with the body colour. Or, with an edge colour, a case of its own
     * colours: its back is the picture cases/(id).png (icons/cases.py), and PhoneCaseMesh builds what stands out of it.
     */
    public record Case(String id, String name, String pattern, int edge) {
        Case(String id, String name, String pattern) { this(id, name, pattern, 0); }
        Case(String id, String name, int edge) { this(id, name, "plain", edge); }

        public boolean picture() { return edge != 0; }
        /** Carries the figure of the player's own Minecraft skin. */
        public boolean skin() { return id.equals("skin"); }
    }

    public record Colour(String name, int argb) {}

    public record Wallpaper(String id, String name, int top, int bottom) {}

    public static final List<Model> MODELS = List.of(
            new Model("classic", "Classic", 0.20f, 0.40f, 0.024f, 0.012f, 0.026f, false),
            new Model("slim", "Slim", 0.20f, 0.405f, 0.016f, 0.008f, 0.022f, false),
            new Model("mini", "Mini", 0.17f, 0.332f, 0.024f, 0.012f, 0.024f, false),
            new Model("rugged", "Rugged", 0.22f, 0.42f, 0.036f, 0.020f, 0.034f, true));

    public static final List<Case> CASES = List.of(
            new Case("none", "No case", "plain"),
            new Case("skin", "Your skin", 0xFF79B8F2),
            new Case("dog", "Dog", 0xFFA06F40),
            new Case("frog", "Frog", 0xFF549536),
            new Case("cat", "Cat", 0xFF868994),
            new Case("panda", "Panda", 0xFFE6E6E0),
            new Case("bunny", "Bunny", 0xFFEAE4DE),
            new Case("axolotl", "Axolotl", 0xFFF0A9C8),
            new Case("bee", "Bee", 0xFFE8B02C),
            new Case("creeper", "Creeper", 0xFF4C9C40),
            new Case("melon", "Melon", 0xFF5C9528),
            new Case("ender", "Enderman", 0xFF17141C),
            new Case("magma", "Magma block", 0xFF4A2018),
            new Case("cherry", "Cherry tree", 0xFFEBA3CA),
            new Case("carbon", "Carbon fibre", "carbon"),
            new Case("leather", "Leather", "leather"),
            new Case("grid", "Grid", "grid"),
            new Case("stripes", "Racing stripes", "stripes"),
            new Case("sparkle", "Sparkle", "sparkle"));

    public static final List<Colour> COLOURS = List.of(
            new Colour("Graphite", 0xFF2B2E35), new Colour("Silver", 0xFFC9CDD4), new Colour("Midnight", 0xFF1C2540),
            new Colour("Gold", 0xFFD9B26A), new Colour("Rose", 0xFFE3A5A9), new Colour("Forest", 0xFF2F5D45),
            new Colour("Ocean", 0xFF2C6E9E), new Colour("Lava", 0xFFC0392B), new Colour("Lilac", 0xFF9B7FD0),
            new Colour("Sunshine", 0xFFF2C94C));

    /** "theme" uses the current theme's own gradient. */
    public static final List<Wallpaper> WALLPAPERS = List.of(
            new Wallpaper("theme", "Theme default", 0, 0),
            new Wallpaper("sunset", "Sunset", 0xFFFF7E5F, 0xFF2D1B4E),
            new Wallpaper("ocean", "Ocean", 0xFF2193B0, 0xFF0B2545),
            new Wallpaper("forest", "Forest", 0xFF3E7C4F, 0xFF0F2417),
            new Wallpaper("aurora", "Aurora", 0xFF00C9A7, 0xFF3A1C71),
            new Wallpaper("nether", "Nether", 0xFF8E1B1B, 0xFF1A0505),
            new Wallpaper("end", "The End", 0xFF6B4E9B, 0xFF0C0A14),
            new Wallpaper("graphite", "Graphite", 0xFF4B4F58, 0xFF15171B));

    public static Model model(String id) { return MODELS.stream().filter(m -> m.id().equals(id)).findFirst().orElse(MODELS.get(0)); }
    public static Case phoneCase(String id) { return CASES.stream().filter(c -> c.id().equals(id)).findFirst().orElse(CASES.get(0)); }
    public static Colour colour(int index) { return COLOURS.get(Math.floorMod(index, COLOURS.size())); }
    public static Wallpaper wallpaper(String id) { return WALLPAPERS.stream().filter(w -> w.id().equals(id)).findFirst().orElse(WALLPAPERS.get(0)); }

    /** Next id in a list, wrapping; for settings buttons that cycle through choices. */
    public static <T> String next(List<T> list, java.util.function.Function<T, String> id, String current) {
        for (int i = 0; i < list.size(); i++) if (id.apply(list.get(i)).equals(current)) return id.apply(list.get((i + 1) % list.size()));
        return id.apply(list.get(0));
    }
}
