package io.quarkiverse.googlecloudservices.pubsub.push;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.quarkus.runtime.LaunchMode;

class FunctionsPushServerAddressProviderTest {

    private final Config config = mock(Config.class);

    @BeforeEach
    void setup() {
        property(FunctionsPushServerAddressProvider.PORT_PROPERTY, null);
        property(FunctionsPushServerAddressProvider.TEST_PORT_PROPERTY, null);
    }

    private void property(String name, Integer value) {
        when(config.getOptionalValue(name, Integer.class)).thenReturn(Optional.ofNullable(value));
    }

    private int resolve(LaunchMode mode, String portVariable) {
        return FunctionsPushServerAddressProvider.resolvePort(config, mode, portVariable);
    }

    @Test
    void configuredPortWins() {
        property(FunctionsPushServerAddressProvider.PORT_PROPERTY, 1234);
        assertEquals(1234, resolve(LaunchMode.TEST, "9000"));
        assertEquals(1234, resolve(LaunchMode.NORMAL, "9000"));
    }

    @Test
    void testModeUsesTestPort() {
        assertEquals(8081, resolve(LaunchMode.TEST, "9000"));
        property(FunctionsPushServerAddressProvider.TEST_PORT_PROPERTY, 4321);
        assertEquals(4321, resolve(LaunchMode.TEST, "9000"));
    }

    @Test
    void productionUsesPortVariable() {
        assertEquals(9000, resolve(LaunchMode.NORMAL, "9000"));
    }

    @Test
    void productionDefaultsTo8080() {
        assertEquals(8080, resolve(LaunchMode.NORMAL, null));
        assertEquals(8080, resolve(LaunchMode.NORMAL, ""));
    }
}
