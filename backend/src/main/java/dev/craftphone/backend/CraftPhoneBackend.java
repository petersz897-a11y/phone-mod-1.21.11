package dev.craftphone.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@org.springframework.scheduling.annotation.EnableScheduling
public class CraftPhoneBackend {
    public static void main(String[] args) { SpringApplication.run(CraftPhoneBackend.class, args); }
}
