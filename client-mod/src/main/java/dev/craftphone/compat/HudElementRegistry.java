//? file <1.21.6
package dev.craftphone.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.util.Identifier;

/** Fabric's own class of this name, for versions whose Fabric API doesn't have it. Filled while the game starts. */
public final class HudElementRegistry {
    private HudElementRegistry() {}

    private static final Map<Identifier, UnaryOperator<HudElement>> REPLACED = new HashMap<>();
    private static final Map<Identifier, List<HudElement>> AFTER = new HashMap<>();

    public static void attachElementAfter(Identifier part, Identifier id, HudElement element) {
        AFTER.computeIfAbsent(part, p -> new ArrayList<>()).addFirst(element); // the last one attached comes right after the part
    }

    public static void replaceElement(Identifier part, UnaryOperator<HudElement> replacement) { REPLACED.put(part, replacement); }

    public static void addLast(Identifier id, HudElement element) { attachElementAfter(VanillaHudElements.CHAT, id, element); }

    /** Draws one part of Minecraft's HUD with everything that belongs to it. */
    public static void render(Identifier part, HudElement original, DrawContext ctx, RenderTickCounter counter) {
        REPLACED.getOrDefault(part, UnaryOperator.identity()).apply(original).render(ctx, counter);
        var m = ctx.getMatrices();
        for (HudElement e : AFTER.getOrDefault(part, List.of())) {
            m.push();
            m.translate(0, 0, 100); // these versions sort the HUD by depth: in front of the part, behind the next one
            e.render(ctx, counter);
            m.pop();
        }
    }
}
