package dev.craftphone.svc;

import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.Event;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import de.maxhenkel.voicechat.api.events.MicrophoneMuteEvent;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerStateChangedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatDisableEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Simple Voice Chat plugin, registered through the "voicechat" entrypoint in fabric.mod.json, so voice chat instantiates it
 * only when it is installed. Server side it hands voice chat's group API to the {@link CallRouter}; client side it records
 * the connection / mute / disabled state voice chat reports. Any linkage failure (incompatible voice chat version) turns off
 * this integration only; calls keep working on the CraftPhone relay.
 */
public final class CraftPhoneSvcPlugin implements VoicechatPlugin {
    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");

    @Override
    public String getPluginId() { return "craftphone"; }

    @Override
    public void initialize(VoicechatApi api) {
        if (!SvcStatus.apiCompatible()) {
            SvcStatus.disabledReason = "Voice chat API " + SvcStatus.apiVersion() + " is older than " + SvcStatus.MIN_API;
            LOG.warn("[CraftPhone] Simple Voice Chat integration disabled: {}", SvcStatus.disabledReason);
            return;
        }
        LOG.info("[CraftPhone] Simple Voice Chat integration loaded (voice chat API {})", SvcStatus.apiVersion());
    }

    @Override
    public void registerEvents(EventRegistration r) {
        if (!SvcStatus.apiCompatible()) return;
        boolean companion = !Boolean.getBoolean("craftphone.companion.disabled");
        if (companion) {
            on(r, VoicechatServerStartedEvent.class, e -> SvcServerBridge.started(e.getVoicechat()));
            on(r, VoicechatServerStoppedEvent.class, e -> SvcServerBridge.stopped());
            on(r, PlayerStateChangedEvent.class, e -> CallRouter.voiceStateChanged());
            on(r, MicrophonePacketEvent.class, e -> bridge(b -> b.onMicrophone(e)));
            on(r, JoinGroupEvent.class, e -> bridge(b -> b.onJoin(e)));
            on(r, LeaveGroupEvent.class, e -> bridge(b -> b.onLeave(e)));
        }
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
            on(r, ClientVoicechatConnectionEvent.class, e -> {
                SvcStatus.clientConnected = e.isConnected();
                SvcStatus.clientMuted = e.getVoicechat().isMuted();
                SvcStatus.clientDisabled = e.getVoicechat().isDisabled();
            });
            on(r, MicrophoneMuteEvent.class, e -> SvcStatus.clientMuted = e.isDisabled());
            on(r, VoicechatDisableEvent.class, e -> SvcStatus.clientDisabled = e.isDisabled());
        }
    }

    private static void bridge(Consumer<SvcServerBridge> action) {
        SvcServerBridge b = SvcServerBridge.current();
        if (b != null) action.accept(b);
    }

    private static <T extends Event> void on(EventRegistration r, Class<T> type, Consumer<T> handler) {
        r.registerEvent(type, e -> {
            if (SvcStatus.disabledReason != null) return;
            try { handler.accept(e); }
            catch (LinkageError err) { // the installed voice chat lacks something this build uses
                SvcStatus.disabledReason = "Incompatible Simple Voice Chat: " + err;
                LOG.error("[CraftPhone] Simple Voice Chat integration disabled", err);
                CallRouter.setVoiceGroups(null);
            } catch (RuntimeException ex) { LOG.warn("[CraftPhone] Simple Voice Chat event {} failed", type.getSimpleName(), ex); }
        });
    }
}
