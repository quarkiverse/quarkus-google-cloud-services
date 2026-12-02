package io.quarkiverse.googlecloudservices.firebase.deployment.testcontainers;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CustomFirebaseConfigReaderTest {

    private final CustomFirebaseConfigReader reader = new CustomFirebaseConfigReader();

    @TempDir
    Path tempDir;

    @Test
    void acceptsHostsSetToAllInterfaces() throws IOException {
        var firebaseJson = writeFirebaseJson("""
                {
                  "emulators": {
                    "auth": {
                      "host": "0.0.0.0"
                    },
                    "firestore": {
                      "host": "0.0.0.0"
                    }
                  }
                }
                """);

        assertDoesNotThrow(() -> reader.validateEmulatorHosts(firebaseJson));
    }

    @Test
    void acceptsMissingOrBlankHosts() throws IOException {
        var firebaseJson = writeFirebaseJson("""
                {
                  "emulators": {
                    "firestore": {
                      "port": 8080
                    },
                    "storage": {
                      "host": ""
                    },
                    "ui": {
                      "host": "  "
                    }
                  }
                }
                """);

        assertDoesNotThrow(() -> reader.validateEmulatorHosts(firebaseJson));
    }

    @Test
    void acceptsMissingEmulatorsSection() throws IOException {
        var firebaseJson = writeFirebaseJson("{}");

        assertDoesNotThrow(() -> reader.validateEmulatorHosts(firebaseJson));
    }

    @Test
    void rejectsHostsThatAreNotReachableFromOutsideTheContainer() throws IOException {
        var firebaseJson = writeFirebaseJson("""
                {
                  "emulators": {
                    "auth": {
                      "host": "127.0.0.1"
                    },
                    "firestore": {
                      "host": "localhost"
                    },
                    "tasks": {
                      "host": "192.168.1.1"
                    }
                  }
                }
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> reader.validateEmulatorHosts(firebaseJson));

        assertAll(
                () -> assertTrue(exception.getMessage().contains("all emulator hosts must be set to 0.0.0.0")),
                () -> assertTrue(exception.getMessage().contains("auth=127.0.0.1")),
                () -> assertTrue(exception.getMessage().contains("firestore=localhost")),
                () -> assertTrue(exception.getMessage().contains("tasks=192.168.1.1")));
    }

    private Path writeFirebaseJson(String content) throws IOException {
        var firebaseJson = tempDir.resolve("firebase.json");
        Files.writeString(firebaseJson, content);
        return firebaseJson;
    }
}
