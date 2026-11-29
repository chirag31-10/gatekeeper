package com.chirag.gatekeeper.gateway.controller;

import com.chirag.gatekeeper.gateway.dto.responseDto.HealthResponse;
import com.chirag.gatekeeper.gateway.service.GatewayConfigurationLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/health")
public class HealthController {

    private final String serviceName;
    private final String serviceDescription;
    private final GatewayConfigurationLoader configuration;

    public HealthController(@Value("${info.app.name}") String serviceName,
                            @Value("${info.app.description}") String serviceDescription,
                            GatewayConfigurationLoader configuration) {
        this.serviceName = serviceName;
        this.serviceDescription = serviceDescription;
        this.configuration = configuration;
    }

    @GetMapping
    public ResponseEntity<HealthResponse> health() {
        if (!configuration.isLoaded()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new HealthResponse(serviceName, serviceDescription, "LOADING_ROUTES"));
        }
        return ResponseEntity.ok(
                new HealthResponse(serviceName, serviceDescription, "UP"));
    }
}
