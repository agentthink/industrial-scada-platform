package com.industrial.bootstrap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.industrial")
@EnableScheduling
public class IndustrialPlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(IndustrialPlatformApplication.class, args);
    }
}
