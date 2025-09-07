package com.dndwithai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class DnDWithAIApplication {

    public static void main(String[] args) {
        SpringApplication.run(DnDWithAIApplication.class, args);
    }

}
