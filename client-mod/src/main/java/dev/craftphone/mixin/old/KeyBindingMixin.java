//? file <1.21.9
package dev.craftphone.mixin.old;

import java.util.List;
import java.util.Map;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * These versions give a key to only one of the actions that use it. When the phone shares a key with something else
 * (G is also Minecraft's quick actions), both get it, as in newer versions.
 */
@Mixin(KeyBinding.class)
abstract class KeyBindingMixin {
    @Shadow @Final private static Map<String, KeyBinding> KEYS_BY_ID;
    @Shadow @Final private static Map<InputUtil.Key, KeyBinding> KEY_TO_BINDINGS;
    @Shadow private InputUtil.Key boundKey;
    @Shadow private int timesPressed;

    /** The other actions on this key, when one of all of them is the phone's. */
    private static List<KeyBinding> craftphone$sharing(InputUtil.Key key) {
        if (key.equals(InputUtil.UNKNOWN_KEY)) return List.of();
        List<KeyBinding> all = KEYS_BY_ID.values().stream().filter(k -> key.equals(((KeyBindingMixin) (Object) k).boundKey)).toList();
        if (all.stream().noneMatch(k -> k.getTranslationKey().startsWith("key.craftphone."))) return List.of();
        KeyBinding served = KEY_TO_BINDINGS.get(key);
        return all.stream().filter(k -> k != served).toList();
    }

    @Inject(method = "onKeyPressed", at = @At("TAIL"))
    private static void craftphone$press(InputUtil.Key key, CallbackInfo ci) {
        craftphone$sharing(key).forEach(k -> ((KeyBindingMixin) (Object) k).timesPressed++);
    }

    @Inject(method = "setKeyPressed", at = @At("TAIL"))
    private static void craftphone$hold(InputUtil.Key key, boolean pressed, CallbackInfo ci) {
        craftphone$sharing(key).forEach(k -> k.setPressed(pressed));
    }
}
