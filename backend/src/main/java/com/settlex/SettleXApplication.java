package com.settlex;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * SettleX backend entry point.
 *
 * <p>Modular monolith organised by feature layer (controller, service, repository,
 * entity, dto, mapper, algorithm, validation, audit, security, config, exception, common).</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableCaching
@EnableScheduling
public class SettleXApplication {

    public static void main(String[] args) {
        SpringApplication.run(SettleXApplication.class, args);
    }
}
