package io.quarkiverse.googlecloudservices.pubsub.push;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

import io.quarkus.runtime.LaunchMode;

/**
 * Resolves the port a function listens on, which works without configuration both in tests and in Google Cloud. In
 * order of precedence:
 * <ol>
 * <li><code>quarkus.google.cloud.pubsub.push.functions.port</code>, an optional override</li>
 * <li>in test mode, the port of the Quarkus function test server (<code>quarkus.http.test-port</code>)</li>
 * <li>the <code>PORT</code> environment variable, as set by Google Cloud</li>
 * <li>8080, the default of the Functions Framework</li>
 * </ol>
 * Note that this is the port inside the runtime. It is not part of the public URL of a deployed function.
 */
@ApplicationScoped
public class FunctionsPushServerAddressProvider implements PushServerAddressProvider {

    static final String PORT_PROPERTY = "quarkus.google.cloud.pubsub.push.functions.port";
    static final String TEST_PORT_PROPERTY = "quarkus.http.test-port";
    private static final int TEST_DEFAULT_PORT = 8081;
    private static final int DEFAULT_PORT = 8080;

    @Override
    public ServerAddress serverAddress() {
        // Looked up on each call, as a random test port is only known after the test server has started
        return new ServerAddress("http",
                resolvePort(ConfigProvider.getConfig(), LaunchMode.current(), System.getenv("PORT")));
    }

    static int resolvePort(Config config, LaunchMode launchMode, String portVariable) {
        Optional<Integer> configured = config.getOptionalValue(PORT_PROPERTY, Integer.class);
        if (configured.isPresent()) {
            return configured.get();
        }
        if (launchMode == LaunchMode.TEST) {
            return config.getOptionalValue(TEST_PORT_PROPERTY, Integer.class).orElse(TEST_DEFAULT_PORT);
        }
        if (portVariable != null && !portVariable.isBlank()) {
            return Integer.parseInt(portVariable.trim());
        }
        return DEFAULT_PORT;
    }
}
