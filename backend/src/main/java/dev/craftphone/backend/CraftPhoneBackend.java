package dev.craftphone.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@org.springframework.scheduling.annotation.EnableScheduling
public class CraftPhoneBackend {
    public static void main(String[] args) {
        // Started by the phone: close properly, with everything saved, when the game has gone (also when it crashed).
        if (java.util.List.of(args).contains("--craftphone.stop-with-parent")) ProcessHandle.current().parent().ifPresent(game -> game.onExit().thenRun(() -> System.exit(0)));
        SpringApplication.run(CraftPhoneBackend.class, args);
    }
}
