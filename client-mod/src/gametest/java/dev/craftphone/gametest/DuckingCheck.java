package dev.craftphone.gametest;

import dev.craftphone.mixin.SoundManagerAccessor;
import dev.craftphone.mixin.SoundSystemAccessor;
import dev.craftphone.os.PhoneOS;
import dev.craftphone.voice.GameAudioDucker;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.sound.SoundCategory;

import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Game sounds are lowered during a live call through the sound system's own volume calculation, ramp smoothly,
 * respect volume changes the player makes mid-call, never touch the game's options, and come back after the call.
 */
final class DuckingCheck {
    private final ClientGameTestContext ctx;
    private final BiConsumer<Boolean, String> check;
    private final Consumer<String> log;
    private double[] optionsBefore;
    private double musicOriginal;

    DuckingCheck(ClientGameTestContext ctx, BiConsumer<Boolean, String> check, Consumer<String> log) {
        this.ctx = ctx; this.check = check; this.log = log;
    }

    private static double[] options(MinecraftClient c) {
        return Arrays.stream(SoundCategory.values()).mapToDouble(cat -> c.options.getSoundVolumeOption(cat).getValue()).toArray();
    }

    /** What the sound system really applies to a full-volume sound of this category right now. */
    private static float applied(MinecraftClient c, SoundCategory cat) {
        return ((SoundSystemAccessor) ((SoundManagerAccessor) c.getSoundManager()).craftphone$soundSystem()).craftphone$adjustedVolume(1f, cat);
    }

    private static float expected(MinecraftClient c, SoundCategory cat, float multiplier) {
        return Math.min(1f, c.options.getSoundVolume(cat)) * multiplier;
    }

    void duringCall() {
        musicOriginal = ctx.computeOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.MUSIC).getValue());
        ctx.runOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.MUSIC).setValue(0.8)); // the test profile has music at 0
        optionsBefore = ctx.computeOnClient(DuckingCheck::options);
        ctx.waitTicks(15);
        check.accept(ctx.computeOnClient(c -> GameAudioDucker.level() == 1f), "in a call: game sounds ducked (level " + ctx.computeOnClient(c -> GameAudioDucker.level()) + ")");
        float amb = ctx.computeOnClient(c -> applied(c, SoundCategory.AMBIENT)), ambWant = ctx.computeOnClient(c -> expected(c, SoundCategory.AMBIENT, 0.3f));
        float mus = ctx.computeOnClient(c -> applied(c, SoundCategory.MUSIC)), musWant = ctx.computeOnClient(c -> expected(c, SoundCategory.MUSIC, 0.2f));
        float ui = ctx.computeOnClient(c -> applied(c, SoundCategory.UI)), uiWant = ctx.computeOnClient(c -> expected(c, SoundCategory.UI, 1f));
        check.accept(Math.abs(amb - ambWant) < 1e-4 && Math.abs(mus - musWant) < 1e-4,
                "sound system applies ambient " + amb + " (want " + ambWant + ", -70%) and music " + mus + " (want " + musWant + ", -80%)");
        check.accept(Math.abs(ui - uiWant) < 1e-4, "phone/UI sounds are not ducked (" + ui + ")");
        check.accept(Arrays.equals(optionsBefore, ctx.computeOnClient(DuckingCheck::options)), "the game's volume options are unchanged");

        // A smooth ramp: switch ducking off and on, sampling every tick.
        ctx.runOnClient(c -> PhoneOS.get().settings().duckGameAudio = false);
        int between = 0;
        for (int i = 0; i < 12; i++) { ctx.waitTick(); float l = ctx.computeOnClient(c -> GameAudioDucker.level()); if (l > 0 && l < 1) between++; }
        check.accept(ctx.computeOnClient(c -> GameAudioDucker.level()) == 0f && between >= 3, "turning it off ramps back up smoothly (" + between + " intermediate ticks)");
        ctx.runOnClient(c -> PhoneOS.get().settings().duckGameAudio = true);
        between = 0;
        for (int i = 0; i < 12; i++) { ctx.waitTick(); float l = ctx.computeOnClient(c -> GameAudioDucker.level()); if (l > 0 && l < 1) between++; }
        check.accept(ctx.computeOnClient(c -> GameAudioDucker.level()) == 1f && between >= 3, "and down again smoothly (" + between + " intermediate ticks)");

        // The player changes a volume mid-call: their new value is used, still ducked.
        ctx.runOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.AMBIENT).setValue(0.5));
        ctx.waitTicks(2);
        amb = ctx.computeOnClient(c -> applied(c, SoundCategory.AMBIENT));
        ambWant = ctx.computeOnClient(c -> expected(c, SoundCategory.AMBIENT, 0.3f));
        check.accept(Math.abs(amb - ambWant) < 1e-4 && ctx.computeOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.AMBIENT).getValue()) == 0.5,
                "player set ambient to 50% mid-call: option kept at 50%, applied " + amb + " (want " + ambWant + ")");
    }

    void afterCall() {
        ctx.waitTicks(15);
        check.accept(ctx.computeOnClient(c -> GameAudioDucker.level()) == 0f, "call over: ducking released");
        boolean exact = ctx.computeOnClient(c -> {
            for (SoundCategory cat : SoundCategory.values()) if (Math.abs(applied(c, cat) - expected(c, cat, 1f)) > 1e-6) return false;
            return true;
        });
        check.accept(exact, "every category back at exactly the player's volume");
        double amb = ctx.computeOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.AMBIENT).getValue());
        check.accept(amb == 0.5, "the player's mid-call change is still there (ambient " + amb + ")");
        double[] restore = optionsBefore;
        ctx.runOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.AMBIENT).setValue(restore[SoundCategory.AMBIENT.ordinal()]));
        check.accept(Arrays.equals(optionsBefore, ctx.computeOnClient(DuckingCheck::options)), "options identical to before the call");
        double music = musicOriginal;
        ctx.runOnClient(c -> c.options.getSoundVolumeOption(SoundCategory.MUSIC).setValue(music));
        log.accept("ducking checks done");
    }
}
