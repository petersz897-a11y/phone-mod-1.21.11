package dev.craftphone.backend.realtime;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WsConfig implements WebSocketConfigurer {
    private final RealtimeHandler handler;
    private final dev.craftphone.backend.calls.VoiceRelay voice;

    public WsConfig(RealtimeHandler handler, dev.craftphone.backend.calls.VoiceRelay voice) { this.handler = handler; this.voice = voice; }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Native clients (the mod) send no Origin header; browsers are not a supported client yet.
        registry.addHandler(handler, "/ws").setAllowedOrigins("*");
        registry.addHandler(voice, "/voice").setAllowedOrigins("*");
    }
}
