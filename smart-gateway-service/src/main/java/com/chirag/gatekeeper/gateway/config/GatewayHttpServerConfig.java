package com.chirag.gatekeeper.gateway.config;

import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.server.ConnectionFactory;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.HttpConfiguration;
import org.springframework.boot.jetty.servlet.JettyServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GatewayHttpServerConfig {

    @Bean
    WebServerFactoryCustomizer<JettyServletWebServerFactory> removableDateHeader() {
        return factory -> factory.addServerCustomizers(server -> {
            for (Connector connector : server.getConnectors()) {
                for (ConnectionFactory connectionFactory : connector.getConnectionFactories()) {
                    if (connectionFactory instanceof HttpConfiguration.ConnectionFactory httpFactory) {
                        HttpConfiguration http = httpFactory.getHttpConfiguration();
                        if (http.getSendDateHeader()) {
                            // Jetty's built-in Date field is persistent. Use a regular field for route policies.
                            http.setSendDateHeader(false);
                            http.addCustomizer((request, headers) -> {
                                headers.putDate(HttpHeader.DATE, System.currentTimeMillis());
                                return request;
                            });
                        }
                    }
                }
            }
        });
    }
}
