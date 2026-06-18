package com.vkrs.api;

import com.vkrs.config.VkrsProperties;
import com.vkrs.security.ControlAuthorizationService;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final VkrsProperties properties;
    private final ControlAuthorizationService authorizationService;

    public SystemController(VkrsProperties properties, ControlAuthorizationService authorizationService) {
        this.properties = properties;
        this.authorizationService = authorizationService;
    }

    @GetMapping("/status")
    public SystemStatusResponse status() {
        return new SystemStatusResponse(
            "vkrs-server",
            Instant.now(),
            properties.getLibrary().getRoot().toAbsolutePath().normalize().toString(),
            properties.getDataDir().toAbsolutePath().normalize().toString(),
            properties.getStation().getDefaultId(),
            authorizationService.isControlAuthRequired()
        );
    }

    public record SystemStatusResponse(
        String service,
        Instant serverTime,
        String libraryRoot,
        String dataDir,
        String defaultStationId,
        boolean controlAuthRequired
    ) {
    }
}
