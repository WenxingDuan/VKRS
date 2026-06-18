package com.vkrs;

import com.vkrs.config.VkrsProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(VkrsProperties.class)
public class VkrsApplication {

    public static void main(String[] args) {
        SpringApplication.run(VkrsApplication.class, args);
    }
}
