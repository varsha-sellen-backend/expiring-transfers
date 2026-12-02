package com.varshasellen.transfers;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ExpiringTransfersApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExpiringTransfersApplication.class, args);
    }
}
