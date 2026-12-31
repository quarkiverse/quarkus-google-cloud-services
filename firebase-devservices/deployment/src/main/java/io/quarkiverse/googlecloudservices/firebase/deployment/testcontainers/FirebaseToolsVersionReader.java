package io.quarkiverse.googlecloudservices.firebase.deployment.testcontainers;

import static io.quarkiverse.googlecloudservices.firebase.deployment.testcontainers.FirebaseEmulatorContainer.DEFAULT_FIREBASE_VERSION;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * This class reads the firebase-tools version we want to use. If a package.json file is detected,
 * which contains a dependency on firebase-tools, this version will automatically be used.
 */
public class FirebaseToolsVersionReader {

    private static final Logger LOGGER = LoggerFactory.getLogger(FirebaseToolsVersionReader.class);

    public static String getFirebaseVersion() {
        var mapper = new JsonMapper();

        LOGGER.info("Trying to auto detect the firebase-tools version to use");

        var packageJsonFile = new File("package.json");

        LOGGER.info("Trying to determine the firebase-tools version from package.json file at {}",
                packageJsonFile.getAbsolutePath());
        try (var reader = new BufferedReader(new InputStreamReader(new FileInputStream(packageJsonFile)))) {
            var packageJson = mapper.readValue(reader, PackageJson.class);

            return packageJson.getFirebaseToolsVersion()
                    .map(FirebaseToolsVersionReader::cleanSemVer)
                    .map(v -> {
                        LOGGER.info("Auto detect the firebase-tools version to use: {}", v);
                        return v;
                    })
                    .orElseGet(() -> {
                        LOGGER.info("Auto detect the firebase-tools version to use: no version found");
                        return DEFAULT_FIREBASE_VERSION;
                    });
        } catch (IOException | JacksonException e) {
            LOGGER.info("package.json file was not found, defaulting to firebase-tools {}", DEFAULT_FIREBASE_VERSION);
            return DEFAULT_FIREBASE_VERSION;
        }
    }

    /**
     * Reads the default firebase-tools version from the package.json file bundled with this extension.
     */
    static String readDefaultVersion() {
        try (var resource = FirebaseToolsVersionReader.class.getResourceAsStream("package.json")) {
            if (resource == null) {
                throw new IllegalStateException("Resource not found: package.json");
            }

            return new JsonMapper().readValue(resource, PackageJson.class)
                    .getFirebaseToolsVersion()
                    .map(FirebaseToolsVersionReader::cleanSemVer)
                    .orElseThrow(() -> new IllegalStateException("No firebase-tools version in package.json resource"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String cleanSemVer(String version) {
        if (version.startsWith("^") || version.startsWith("~")) {
            version = version.substring(1);
        }
        return version;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PackageJson {
        private Map<String, String> dependencies = new HashMap<>();
        private Map<String, String> devDependencies = new HashMap<>();

        public Optional<String> getFirebaseToolsVersion() {
            return Optional
                    .ofNullable(dependencies.get("firebase-tools"))
                    .or(() -> Optional.ofNullable(devDependencies.get("firebase-tools")));
        }

        public Map<String, String> getDependencies() {
            return dependencies;
        }

        public void setDependencies(Map<String, String> dependencies) {
            this.dependencies = dependencies;
        }

        public Map<String, String> getDevDependencies() {
            return devDependencies;
        }

        public void setDevDependencies(Map<String, String> devDependencies) {
            this.devDependencies = devDependencies;
        }
    }
}
