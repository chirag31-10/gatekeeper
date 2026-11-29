package com.chirag.gatekeeper.gateway.service;

import com.chirag.gatekeeper.gateway.client.ManagementApiClient;
import com.chirag.gatekeeper.gateway.dto.responseDto.GatewayRoute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayConfigurationLoader.class);

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;
    private final int startupAttempts;
    private volatile boolean loaded;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient, RouteRegistry routeRegistry,
                                      @Value("${gateway.configuration.startup-attempts:1}") int startupAttempts) {
        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
        this.startupAttempts = Math.max(1, startupAttempts);
    }

    @Override
    public void run(ApplicationArguments arguments) throws InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                refresh();
                return;
            }
            catch (ResourceAccessException | HttpServerErrorException exception) {
                if (attempt >= startupAttempts) {
                    throw exception;
                }
                LOG.info("Management unavailable during startup, retrying route load ({}/{})", attempt, startupAttempts);
                TimeUnit.SECONDS.sleep(2);
            }
        }
    }

    public synchronized void refresh() {
        List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();
        if (routes == null) {
            throw new IllegalStateException("Management returned an empty route response body");
        }
        routeRegistry.replaceAll(routes);
        loaded = true;
    }

    public boolean isLoaded() {
        return loaded;
    }
}
