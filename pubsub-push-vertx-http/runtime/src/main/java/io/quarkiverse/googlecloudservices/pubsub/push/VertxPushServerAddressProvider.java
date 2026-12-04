package io.quarkiverse.googlecloudservices.pubsub.push;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import io.quarkus.vertx.http.HttpServer;

/**
 * Resolves the push server address from the Quarkus HTTP server.
 */
@ApplicationScoped
public class VertxPushServerAddressProvider implements PushServerAddressProvider {

    @Inject
    Instance<HttpServer> httpServer;

    @Override
    public ServerAddress serverAddress() {
        var server = httpServer.get();
        if (server.getPort() != -1) {
            return new ServerAddress("http", server.getPort());
        }
        if (server.getSecurePort() != -1) {
            return new ServerAddress("https", server.getSecurePort());
        }
        throw new IllegalStateException(
                "Cannot get the endpoint URL when push is enabled but no HTTP port can be resolved");
    }
}
