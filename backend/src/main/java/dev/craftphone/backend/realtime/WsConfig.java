package dev.craftphone.backend.realtime;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WsConfig implements WebSocketConfigurer {
    private final RealtimeHandler handler;

    public WsConfig(RealtimeHandler handler) { this.handler = handler; }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Native clients (the mod) send no Origin header; browsers are not a supported client yet.
        registry.addHandler(handler, "/ws").setAllowedOrigins("*");
    }
}
