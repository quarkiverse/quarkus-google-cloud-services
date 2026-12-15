package io.quarkiverse.googlecloudservices.firebase.deployment.testcontainers;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.apache.commons.lang3.SystemUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.images.builder.dockerfile.DockerfileBuilder;

import com.github.dockerjava.api.DockerClient;
import com.sun.security.auth.module.UnixSystem;

/**
 * Testcontainers container to run Firebase emulators from Docker.
 */
public class FirebaseEmulatorContainer extends GenericContainer<FirebaseEmulatorContainer> {

    private static final Logger LOGGER = LoggerFactory.getLogger(FirebaseEmulatorContainer.class);

    private static final String FIREBASE_ROOT = "/srv/firebase";
    private static final String FIREBASE_HOSTING_PATH = FIREBASE_ROOT + "/" + FirebaseJsonBuilder.FIREBASE_HOSTING_SUBPATH;
    private static final String EMULATOR_DATA_PATH = FIREBASE_ROOT + "/data";
    private static final String EMULATOR_EXPORT_PATH = EMULATOR_DATA_PATH + "/emulator-data";

    /**
     * Set of possible emulators (or components/services).
     */
    public enum Emulator {
        /**
         * Firebase Auth emulator
         */
        AUTHENTICATION(
                9099,
                "auth",
                "auth"),
        /**
         * Emulator UI, not a real emulator, but allows exposing the UI on a predefined port
         */
        EMULATOR_SUITE_UI(
                4000,
                "ui",
                "ui"),
        /**
         * Emulator Hub API port
         */
        EMULATOR_HUB(
                4400,
                "hub",
                null),
        /**
         * Emulator UI Logging endpoint
         */
        LOGGING(
                4500,
                "logging",
                null),
        /**
         * CLoud functions emulator
         */
        CLOUD_FUNCTIONS(
                5001,
                "functions",
                "functions"),
        /**
         * Event Arc emulator
         */
        EVENT_ARC(
                9299,
                "eventarc",
                "eventarc"),
        /**
         * Realtime database emulator
         */
        REALTIME_DATABASE(
                9000,
                "database",
                "database"),
        /**
         * Firestore emulator
         */
        CLOUD_FIRESTORE(
                8080,
                "firestore",
                "firestore"),
        /**
         * Firestore websocket port, This emulator always need to be specified in conjunction with CLOUD_FIRESTORE.
         */
        CLOUD_FIRESTORE_WS(
                9150,
                null,
                null),
        /**
         * Cloud storage emulator
         */
        CLOUD_STORAGE(
                9199,
                "storage",
                "storage"),
        /**
         * Firebase hosting emulator
         */
        FIREBASE_HOSTING(
                5000,
                "hosting",
                "hosting"),
        /**
         * Pub/sub emulator
         */
        PUB_SUB(
                8085,
                "pubsub",
                "pubsub");

        /**
         * The default port on which the emulator is running.
         */
        public final int defaultPort;
        final String configProperty;
        final String emulatorName;

        Emulator(int defaultPort, String configProperty, String onlyArgument) {
            this.defaultPort = defaultPort;
            this.configProperty = configProperty;
            this.emulatorName = onlyArgument;
        }

    }

    /**
     * Record to hold an exposed port of an emulator.
     *
     * @param fixedPort The exposed port or null in case it is a random port
     */
    public record ExposedPort(Integer fixedPort) {

        public static final ExposedPort RANDOM_PORT = new ExposedPort(null);

        boolean isFixed() {
            return fixedPort != null;
        }
    }

    /**
     * The docker image configuration
     *
     * @param imageName The name of the docker image
     * @param userId The user id to run the docker image
     * @param groupId The group id to run the docker image
     * @param followStdOut Pipe stdout of the container to stdout of the host
     * @param followStdErr Pipe stderr of the container to stderr of the host
     * @param afterStart Callback to handle additional logic after the container has started.
     */
    public record DockerConfig(
            String imageName,
            Optional<Integer> userId,
            Optional<Integer> groupId,
            boolean followStdOut,
            boolean followStdErr,
            boolean useSharedNetwork,
            Map<String, String> envVars,
            Consumer<FirebaseEmulatorContainer> afterStart) {

        /**
         * Default settings
         */
        public static final DockerConfig DEFAULT = new DockerConfig(
                DEFAULT_IMAGE_NAME,
                Optional.empty(),
                Optional.empty(),
                true,
                true,
                false,
                new HashMap<>(),
                null);
    }

    /**
     * Record to hold the argument for the CLI executable.
     *
     * @param projectId The project ID, needed when running with the auth emulator
     * @param token The Google Cloud CLI token to use for authentication. Needed for firebase hosting
     * @param javaToolOptions The options to pass to the java based emulators
     * @param emulatorData The path to the directory where to store the emulator data
     * @param importExport Specify whether to import, export or do both with the emulator data
     * @param experiments Firebase experiments to enable on the docker image
     * @param debug Whether to run with the --debug flag
     */
    public record CliArgumentsConfig(
            Optional<String> projectId,
            Optional<String> token,
            Optional<String> javaToolOptions,
            Optional<Path> emulatorData,
            ImportExport importExport,
            Optional<Set<String>> experiments,
            boolean debug) {
        public static final CliArgumentsConfig DEFAULT = new CliArgumentsConfig(
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ImportExport.IMPORT_EXPORT,
                Optional.of(new HashSet<>()),
                false);
    }

    /**
     * Behaviour of the import/export data.
     */
    public enum ImportExport {
        /**
         * Only import the data
         */
        IMPORT_ONLY(true, false),

        /**
         * Only export the data
         */
        EXPORT_ONLY(false, true),

        /**
         * Both import and export the data.
         */
        IMPORT_EXPORT(true, true);

        private final boolean doImport;
        private final boolean doExport;

        ImportExport(boolean doImport, boolean doExport) {
            this.doImport = doImport;
            this.doExport = doExport;
        }

        boolean isDoImport() {
            return doImport;
        }

        boolean isDoExport() {
            return doExport;
        }
    }

    /**
     * Firebase hosting configuration
     *
     * @param hostingContentDir The path to the directory containing the hosting content, as declared by a custom
     *        firebase.json's own {@code hosting.public}/{@code hosting.source} field (or set directly via
     *        {@link FirebaseConfigBuilder#withHostingPath(Path)} when not reading from a firebase.json at all).
     *        firebase-tools requires this to stay relative to firebase.json's own location, so this value is never
     *        touched by {@link Builder#overrideHostingPath(Path)} -- see {@link #hostingOverride}.
     * @param hostingOverride A caller-supplied host-side bind-mount source that takes precedence over
     *        {@link #hostingContentDir} for locating the actual hosting content on disk, without affecting the
     *        container-side path firebase-tools itself uses (which is always derived from
     *        {@link #hostingContentDir}). Unlike {@link #hostingContentDir}, this may be absolute -- host-side path
     *        resolution is environment-specific (e.g. a CI container's own bind-mount namespace) and has no
     *        bearing on firebase.json's relative-path requirement. Set via
     *        {@link Builder#overrideHostingPath(Path)}.
     * @param viteHmrPort The port the project's own vite.config.js configures the Vite dev server (and therefore
     *        its HMR client) to use, or empty to use Vite's default (see {@link ViteWebFramework#DEFAULT_HMR_PORT})
     */
    public record HostingConfig(
            Optional<Path> hostingContentDir,
            Optional<Path> hostingOverride,
            Optional<Integer> viteHmrPort) {

        public static final HostingConfig DEFAULT = new HostingConfig(
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
    }

    /**
     * Cloud storage configuration
     *
     * @param rulesFile Cloud storage rules file
     */
    public record StorageConfig(
            Optional<Path> rulesFile) {

        public static final StorageConfig DEFAULT = new StorageConfig(
                Optional.empty());
    }

    /**
     * Firestore configuration
     *
     * @param rulesFile The rules file
     * @param indexesFile The indexes file
     */
    public record FirestoreConfig(
            Optional<Path> rulesFile,
            Optional<Path> indexesFile) {

        public static final FirestoreConfig DEFAULT = new FirestoreConfig(
                Optional.empty(),
                Optional.empty());
    }

    /**
     * Functions configuration
     *
     * @param functionsPath The location for the functions sources
     * @param ignores The files to ignore when creating the function
     */
    public record FunctionsConfig(
            Optional<Path> functionsPath,
            String[] ignores) {

        public static FunctionsConfig DEFAULT = new FunctionsConfig(
                Optional.empty(),
                new String[0]);
    }

    /**
     * The firebase configuration, this record mimics the various items which can be configured using the
     * firebase.json file.
     *
     * @param hostingConfig The firebase hosting configuration
     * @param storageConfig The storage configuration
     * @param firestoreConfig The firestore configuration
     * @param functionsConfig The functions configuration
     * @param services The exposed services configuration
     */
    public record FirebaseConfig(
            HostingConfig hostingConfig,
            StorageConfig storageConfig,
            FirestoreConfig firestoreConfig,
            FunctionsConfig functionsConfig,
            Map<Emulator, ExposedPort> services) {

        /**
         * Returns the container-internal emulator port for the given emulator.
         *
         * @param emulator The emulator
         * @return The emulator port
         */
        public int emulatorPort(Emulator emulator) {
            return Optional.ofNullable(services.get(emulator))
                    .flatMap(p -> Optional.ofNullable(p.fixedPort()))
                    .orElse(emulator.defaultPort);
        }
    }

    /**
     * Describes the Firebase emulator configuration.
     *
     * @param dockerConfig The docker configuration
     * @param firebaseVersion The firebase version to use
     * @param cliArguments The arguments to the CLI
     * @param customFirebaseJson The path to a custom firebase
     * @param firebaseConfig The firebase configuration
     */
    public record EmulatorConfig(
            DockerConfig dockerConfig,
            String firebaseVersion,
            CliArgumentsConfig cliArguments,
            Optional<Path> customFirebaseJson,
            FirebaseConfig firebaseConfig) {

        /**
         * Returns the container-internal emulator port for the given emulator.
         *
         * @param emulator The emulator
         * @return The emulator port
         */
        public int emulatorPort(Emulator emulator) {
            return firebaseConfig.emulatorPort(emulator);
        }

        /**
         * Returns the enabled emulators
         */
        public Set<Emulator> emulators() {
            return firebaseConfig.services().keySet();
        }

        /**
         * Describes everything that determines the behaviour of the container, using plain JDK types only. This
         * allows comparing two configurations (also when they were created by different classloaders) to decide
         * whether a running container can be reused.
         * <p>
         * Beyond the plain values, this includes the content of the files the container is built from (the
         * firebase.json, rules and indexes files). A configuration which refers to the same file name can
         * resolve to different content, e.g. after switching branches. The hosting, functions and emulator data
         * directories are bind-mounted, so only their location is relevant.
         *
         * @return The fingerprint, sorted by key
         */
        public Map<String, String> reuseFingerprint() {
            var fingerprint = new TreeMap<String, String>();

            fingerprint.put("firebaseVersion", String.valueOf(firebaseVersion));

            fingerprint.put("docker.imageName", dockerConfig.imageName());
            fingerprint.put("docker.useSharedNetwork", String.valueOf(dockerConfig.useSharedNetwork()));
            fingerprint.put("docker.envVars", new TreeMap<>(dockerConfig.envVars()).toString());

            fingerprint.put("cli.projectId", asString(cliArguments.projectId()));
            fingerprint.put("cli.emulatorData", asPath(cliArguments.emulatorData()));
            fingerprint.put("cli.importExport", String.valueOf(cliArguments.importExport()));
            fingerprint.put("cli.experiments", new TreeSet<>(cliArguments.experiments().orElse(Set.of())).toString());

            fingerprint.put("customFirebaseJson", asPath(customFirebaseJson));
            fingerprint.put("customFirebaseJson.sha256", fileHash(customFirebaseJson));

            // Includes the emulators without a Quarkus config property, like the logging one
            firebaseConfig.services().forEach((emulator, port) -> fingerprint.put("emulator." + emulator.name(),
                    port.isFixed() ? String.valueOf(port.fixedPort()) : "random"));

            var hosting = firebaseConfig.hostingConfig();
            fingerprint.put("hosting.contentDir", asPath(hosting.hostingContentDir()));
            fingerprint.put("hosting.override", asPath(hosting.hostingOverride()));
            fingerprint.put("hosting.viteHmrPort", asString(hosting.viteHmrPort()));

            var functions = firebaseConfig.functionsConfig();
            fingerprint.put("functions.path", asPath(functions.functionsPath()));
            fingerprint.put("functions.ignores", Arrays.toString(functions.ignores()));

            var storage = firebaseConfig.storageConfig();
            fingerprint.put("storage.rules", asPath(storage.rulesFile()));
            fingerprint.put("storage.rules.sha256", fileHash(storage.rulesFile()));

            var firestore = firebaseConfig.firestoreConfig();
            fingerprint.put("firestore.rules", asPath(firestore.rulesFile()));
            fingerprint.put("firestore.rules.sha256", fileHash(firestore.rulesFile()));
            fingerprint.put("firestore.indexes", asPath(firestore.indexesFile()));
            fingerprint.put("firestore.indexes.sha256", fileHash(firestore.indexesFile()));

            return fingerprint;
        }

        private static String asString(Optional<?> value) {
            return value.map(Object::toString).orElse("");
        }

        private static String asPath(Optional<Path> path) {
            return path.map(p -> p.toAbsolutePath().normalize().toString()).orElse("");
        }

        private static String fileHash(Optional<Path> path) {
            try {
                if (path.isPresent() && Files.isRegularFile(path.get())) {
                    return sha256(Files.readAllBytes(path.get()));
                }
                return "";
            } catch (IOException e) {
                throw new IllegalStateException("Unable to read " + path.get(), e);
            }
        }

        private static String sha256(byte[] content) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * The name of the image built to run the emulators.
     */
    public static final String IMAGE_NAME = "localhost/testcontainers/firebase";

    // Use node:20 for now because of https://github.com/firebase/firebase-tools/issues/7173
    /**
     * The default image to use for building the docker image.
     */
    public static final String DEFAULT_IMAGE_NAME = "node:20-alpine";
    /**
     * The default version of the firebase tools to install.
     */
    public static final String DEFAULT_FIREBASE_VERSION = "latest";

    /**
     * Builder for the {@link FirebaseEmulatorContainer} configuration.
     */
    public static class Builder {

        private DockerConfig dockerConfig = DockerConfig.DEFAULT;
        private String firebaseVersion = DEFAULT_FIREBASE_VERSION;
        private CliArgumentsConfig cliArguments = CliArgumentsConfig.DEFAULT;

        private Path customFirebaseJson;
        private FirebaseConfig firebaseConfig;

        private Builder() {
        }

        /**
         * Configure the docker options
         *
         * @return THe docker config builder
         */
        public DockerConfigBuilder withDockerConfig() {
            return new DockerConfigBuilder();
        }

        /**
         * Configure the firebase version
         *
         * @param firebaseVersion The firebase version
         * @return The builder
         */
        public Builder withFirebaseVersion(String firebaseVersion) {
            this.firebaseVersion = firebaseVersion;
            return this;
        }

        /**
         * Configure the CLI argument options
         *
         * @return The CLI Builder
         */
        public CliBuilder withCliArguments() {
            return new CliBuilder();
        }

        /**
         * Read the configuration from the custom firebase.json file.
         *
         * @param customFirebaseJson The path to the custom firebase json
         * @return The builder
         * @throws IOException In case the file could not be read.
         */
        public Builder readFromFirebaseJson(Path customFirebaseJson) throws IOException {
            var reader = new CustomFirebaseConfigReader();
            this.firebaseConfig = reader.readFromFirebase(customFirebaseJson);
            this.customFirebaseJson = customFirebaseJson;
            return this;
        }

        /**
         * Override the host-side hosting content directory of the {@link FirebaseConfig} already configured on
         * this builder (typically via {@link #readFromFirebaseJson(Path)}), without disturbing the firebase.json-
         * declared value the container side relies on. See {@link HostingConfig#hostingOverride}.
         *
         * @param hostingContentDir The hosting directory to bind-mount from instead
         * @return This builder
         * @throws IllegalStateException if no {@link FirebaseConfig} has been configured yet
         */
        public Builder overrideHostingPath(Path hostingContentDir) {
            requireFirebaseConfig();
            this.firebaseConfig = new FirebaseConfig(
                    new HostingConfig(
                            this.firebaseConfig.hostingConfig().hostingContentDir(),
                            Optional.of(hostingContentDir),
                            this.firebaseConfig.hostingConfig().viteHmrPort()),
                    this.firebaseConfig.storageConfig(),
                    this.firebaseConfig.firestoreConfig(),
                    this.firebaseConfig.functionsConfig(),
                    this.firebaseConfig.services());
            return this;
        }

        /**
         * The {@link FunctionsConfig} equivalent of {@link #overrideHostingPath(Path)}
         *
         * @param functionsPath The functions source directory to use instead
         * @return This builder
         * @throws IllegalStateException if no {@link FirebaseConfig} has been configured yet
         */
        public Builder overrideFunctionsPath(Path functionsPath) {
            requireFirebaseConfig();
            this.firebaseConfig = new FirebaseConfig(
                    this.firebaseConfig.hostingConfig(),
                    this.firebaseConfig.storageConfig(),
                    this.firebaseConfig.firestoreConfig(),
                    new FunctionsConfig(Optional.of(functionsPath), this.firebaseConfig.functionsConfig().ignores()),
                    this.firebaseConfig.services());
            return this;
        }

        private void requireFirebaseConfig() {
            if (this.firebaseConfig == null) {
                throw new IllegalStateException(
                        "No Firebase configuration has been set yet -- call readFromFirebaseJson(...) or "
                                + "withFirebaseConfig()...done() before overriding a specific path");
            }
        }

        /**
         * Try to auto detect the firebase tools version to use based on the package.json configuration.
         *
         * @return The builder.
         */
        public Builder autoDetectFirebaseToolsVersion() {
            this.firebaseVersion = FirebaseToolsVersionReader.getFirebaseVersion();
            return this;
        }

        /**
         * Configure the firebase emulators
         *
         * @return The firebase config builder
         */
        public FirebaseConfigBuilder withFirebaseConfig() {
            return new FirebaseConfigBuilder();
        }

        /**
         * Build the configuration
         *
         * @return The emulator configuration.
         */
        public EmulatorConfig buildConfig() {
            if (firebaseConfig == null) {
                // Try to autoload the firebase.json configuration
                var defaultFirebaseJson = new File("firebase.json").toPath();

                LOGGER.info("Trying to automatically read firebase config from {}", defaultFirebaseJson);

                try {
                    readFromFirebaseJson(defaultFirebaseJson);
                } catch (IOException e) {
                    throw new IllegalStateException(
                            "Firebase was not configured and could not auto-read from " + defaultFirebaseJson);
                }
            }

            return new EmulatorConfig(
                    dockerConfig,
                    firebaseVersion,
                    cliArguments,
                    Optional.ofNullable(customFirebaseJson),
                    firebaseConfig);
        }

        /**
         * Build the final configuration
         *
         * @return the final configuration.
         */
        public FirebaseEmulatorContainer build() {
            return new FirebaseEmulatorContainer(buildConfig());
        }

        /**
         * Builder for the docker configuration.
         */
        public class DockerConfigBuilder {

            private DockerConfigBuilder() {
            }

            /**
             * Configure the base image to use
             *
             * @param imageName The image name
             * @return The builder
             */
            public DockerConfigBuilder withImage(String imageName) {
                Builder.this.dockerConfig = new DockerConfig(
                        imageName,
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Configure the user id to use within docker
             *
             * @param userId The user id
             * @return The builder
             */
            public DockerConfigBuilder withUserId(int userId) {
                return withUserId(Optional.of(userId));
            }

            /**
             * Try to configure the user id to use within docker from an environment variable.
             *
             * @param env The environment variable
             * @return The builder
             */
            public DockerConfigBuilder withUserIdFromEnv(String env) {
                return withUserId(readIdFromEnv(env));
            }

            private DockerConfigBuilder withUserId(Optional<Integer> userId) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        userId,
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Configure the group id to use within docker
             *
             * @param groupId The group id
             * @return The builder
             */
            public DockerConfigBuilder withGroupId(int groupId) {
                return withGroupId(Optional.of(groupId));
            }

            /**
             * Try to configure the group id to use within docker from an environment variable.
             *
             * @param env The environment variable
             * @return The builder
             */
            public DockerConfigBuilder withGroupIdFromEnv(String env) {
                return withGroupId(readIdFromEnv(env));
            }

            private DockerConfigBuilder withGroupId(Optional<Integer> groupId) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        groupId,
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Try to automatiically detect and set the UID and GID
             *
             * @return The builder
             */
            public DockerConfigBuilder detectUidGid() {
                LOGGER.debug("Detecting uid and gid from OS");
                if (SystemUtils.IS_OS_UNIX) {
                    var unix = new UnixSystem();
                    var uid = (int) unix.getUid();
                    var gid = (int) unix.getGid();

                    LOGGER.info("Auto-detected docker uid: {} and gid: {}", uid, gid);

                    withUserId(uid);
                    withGroupId(gid);
                } else {
                    LOGGER.debug("Not running on a UNIX OS, silently ignoring uid/gid detection");
                }

                return this;
            }

            /**
             * Pipe the container stdout to the host stdout. This can ease debugging of container issues.
             *
             * @param followStdOut Whether to pipe the container stdout to the host stdout
             * @return The builder
             */
            public DockerConfigBuilder followStdOut(boolean followStdOut) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        followStdOut,
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Pipe the container stdout to the host stderr. This can ease debugging of container issues.
             *
             * @param followStdErr Whether to pipe the container stderr to the host stdout
             * @return The builder
             */
            public DockerConfigBuilder followStdErr(boolean followStdErr) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        followStdErr,
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Configure the container to use a shared docker network.
             *
             * @param useSharedNetwork Whether to use a shared network
             * @return The builder
             */
            public DockerConfigBuilder useSharedNetwork(boolean useSharedNetwork) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        useSharedNetwork,
                        Builder.this.dockerConfig.envVars(),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Add additional environment variables to the docker image. These can be picked up by
             * some webframeworks to pass in configuration.
             *
             * @param envVars The environment variables
             * @return THe builder
             */
            public DockerConfigBuilder withEnvVars(Map<String, String> envVars) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        new HashMap<>(envVars),
                        Builder.this.dockerConfig.afterStart());
                return this;
            }

            /**
             * Set a callback to run after the container has started.
             *
             * @param afterStart Callback to be executed after the container has started
             * @return The builder
             */
            public DockerConfigBuilder afterStart(Consumer<FirebaseEmulatorContainer> afterStart) {
                Builder.this.dockerConfig = new DockerConfig(
                        Builder.this.dockerConfig.imageName(),
                        Builder.this.dockerConfig.userId(),
                        Builder.this.dockerConfig.groupId(),
                        Builder.this.dockerConfig.followStdOut(),
                        Builder.this.dockerConfig.followStdErr(),
                        Builder.this.dockerConfig.useSharedNetwork(),
                        Builder.this.dockerConfig.envVars(),
                        afterStart);
                return this;
            }

            /**
             * Finish the docker configuration
             *
             * @return The primary builder
             */
            public Builder done() {
                return Builder.this;
            }

            private Optional<Integer> readIdFromEnv(String env) {
                try {
                    return Optional
                            .ofNullable(System.getenv(env))
                            .map(Integer::valueOf);
                } catch (NumberFormatException e) {
                    return Optional.empty();
                }
            }
        }

        /**
         * Builder for the CLI Arguments configuration
         */
        public class CliBuilder {
            private String projectId;
            private String token;
            private String javaToolOptions;
            private Path emulatorData;
            private ImportExport importExport;
            private Set<String> experiments;
            private boolean debug;

            /**
             * The CLI Builder constructor
             */
            private CliBuilder() {
                this.projectId = Builder.this.cliArguments.projectId.orElse(null);
                this.token = Builder.this.cliArguments.token.orElse(null);
                this.javaToolOptions = Builder.this.cliArguments.javaToolOptions.orElse(null);
                this.emulatorData = Builder.this.cliArguments.emulatorData.orElse(null);
                this.importExport = Builder.this.cliArguments.importExport;
                this.experiments = Builder.this.cliArguments.experiments.orElse(new HashSet<>());
                this.debug = Builder.this.cliArguments.debug;
            }

            /**
             * Configure the project id
             *
             * @param projectId The project id
             * @return The builder
             */
            public CliBuilder withProjectId(String projectId) {
                this.projectId = projectId;
                return this;
            }

            /**
             * Configure the Google auth token to use
             *
             * @param token The token
             * @return The builder
             */
            public CliBuilder withToken(String token) {
                this.token = token;
                return this;
            }

            /**
             * Configure the java tool options
             *
             * @param javaToolOptions The java tool options
             * @return The builder
             */
            public CliBuilder withJavaToolOptions(String javaToolOptions) {
                this.javaToolOptions = javaToolOptions;
                return this;
            }

            /**
             * Configure the location to import/export the emulator data
             *
             * @param emulatorData The emulator data
             * @return The builder
             */
            public CliBuilder withEmulatorData(Path emulatorData) {
                this.emulatorData = emulatorData;
                return this;
            }

            /**
             * Set the import/export behaviour for the specified emulator data. This setting is inactive unless
             * {@link #withEmulatorData(Path)} is set.
             *
             * @param importExport The import/export setting
             * @return The builder
             */
            public CliBuilder withImportExport(ImportExport importExport) {
                this.importExport = importExport;
                return this;
            }

            /**
             * Run the firebase tools with a debug flag
             *
             * @param debug Whether to run with debug or not
             * @return The builder
             */
            public CliBuilder withDebug(boolean debug) {
                this.debug = debug;
                return this;
            }

            /**
             * Add the firebase experiments setting
             *
             * @param experiments The experiments to enable
             * @return The builder
             */
            public CliBuilder withExperiments(Set<String> experiments) {
                this.experiments = new HashSet<>(experiments);
                return this;
            }

            /**
             * Add a single firebase experiment to the set
             *
             * @param experiment The experiment to add
             * @return The builder
             */
            public CliBuilder addExperiment(String experiment) {
                this.experiments.add(experiment);
                return this;
            }

            /**
             * Finish the builder
             *
             * @return The parent builder
             */
            public Builder done() {
                Builder.this.cliArguments = new CliArgumentsConfig(
                        Optional.ofNullable(this.projectId),
                        Optional.ofNullable(this.token),
                        Optional.ofNullable(this.javaToolOptions),
                        Optional.ofNullable(this.emulatorData),
                        this.importExport,
                        Optional.of(this.experiments),
                        this.debug);
                return Builder.this;
            }
        }

        /**
         * Builder for the Firebase configuration
         */
        public class FirebaseConfigBuilder {

            private HostingConfig hostingConfig = HostingConfig.DEFAULT;
            private StorageConfig storageConfig = StorageConfig.DEFAULT;
            private FirestoreConfig firestoreConfig = FirestoreConfig.DEFAULT;
            private FunctionsConfig functionsConfig = FunctionsConfig.DEFAULT;
            private final Map<Emulator, ExposedPort> services = new HashMap<>();

            /**
             * Create a new builder
             */
            public FirebaseConfigBuilder() {
            }

            /**
             * Configure the directory where to find the hosting files
             *
             * @param hostingContentDir The hosting directory
             * @return The builder
             */
            public FirebaseConfigBuilder withHostingPath(Path hostingContentDir) {
                this.hostingConfig = new HostingConfig(
                        Optional.of(hostingContentDir),
                        this.hostingConfig.hostingOverride(),
                        this.hostingConfig.viteHmrPort());
                return this;
            }

            /**
             * Configure the port the project's own vite.config.js configures the Vite dev server (and therefore
             * its HMR client) to use. Only relevant if the hosting directory is detected as a Vite project;
             * defaults to Vite's own default (see {@link ViteWebFramework#DEFAULT_HMR_PORT}) if not set.
             *
             * @param viteHmrPort The Vite HMR port
             * @return The builder
             */
            public FirebaseConfigBuilder withViteHmrPort(int viteHmrPort) {
                this.hostingConfig = new HostingConfig(
                        this.hostingConfig.hostingContentDir(),
                        this.hostingConfig.hostingOverride(),
                        Optional.of(viteHmrPort));
                return this;
            }

            /**
             * Configure the Google Cloud storage rules file
             *
             * @param rulesFile The rules file.
             * @return The builder
             */
            public FirebaseConfigBuilder withStorageRules(Path rulesFile) {
                this.storageConfig = new StorageConfig(
                        Optional.of(rulesFile));
                return this;
            }

            /**
             * Configure the Firestore rules file
             *
             * @param rulesFile The rules file
             * @return The builder
             */
            public FirebaseConfigBuilder withFirestoreRules(Path rulesFile) {
                this.firestoreConfig = new FirestoreConfig(
                        Optional.of(rulesFile),
                        this.firestoreConfig.indexesFile);
                return this;
            }

            /**
             * Configure the firestore indexes file
             *
             * @param indexes The indexes file
             * @return The builder
             */
            public FirebaseConfigBuilder withFirestoreIndexes(Path indexes) {
                this.firestoreConfig = new FirestoreConfig(
                        this.firestoreConfig.rulesFile(),
                        Optional.of(indexes));
                return this;
            }

            /**
             * Configure the input directory for the functions
             *
             * @param functions The path to the functions
             * @return The builder
             */
            public FirebaseConfigBuilder withFunctionsFromPath(Path functions) {
                this.functionsConfig = new FunctionsConfig(
                        Optional.of(functions),
                        this.functionsConfig.ignores());
                return this;
            }

            /**
             * Configure the ignores for the functions directory
             *
             * @param ignores The ignores
             * @return The builder
             */
            public FirebaseConfigBuilder withFunctionIgnores(String[] ignores) {
                this.functionsConfig = new FunctionsConfig(
                        this.functionsConfig.functionsPath,
                        ignores);
                return this;
            }

            /**
             * Include an emulator on a random port
             *
             * @param emulator The emulator
             * @return The builder
             */
            public FirebaseConfigBuilder withEmulator(Emulator emulator) {
                this.services.put(emulator, ExposedPort.RANDOM_PORT);
                return this;
            }

            /**
             * Include emulators on a random port
             *
             * @param emulators The emulators
             * @return The builder
             */
            public FirebaseConfigBuilder withEmulators(Emulator... emulators) {
                for (Emulator emulator : emulators) {
                    withEmulator(emulator);
                }
                return this;
            }

            /**
             * Include an emulator on a fixed port
             *
             * @param emulator The emulator
             * @param port The port to expose on
             * @return The builder
             */
            public FirebaseConfigBuilder withEmulatorOnFixedPort(Emulator emulator, int port) {
                this.services.put(emulator, new ExposedPort(port));
                return this;
            }

            /**
             * Include emulators on fixed ports
             *
             * @param emulatorsAndPorts Alternating the {@link Emulator} and the {@link Integer} port.
             * @return The builder
             * @throws IllegalArgumentException In case the arguments don't alternate between Emulator and Port.
             */
            public FirebaseConfigBuilder withEmulatorsOnPorts(Object... emulatorsAndPorts) {
                if (emulatorsAndPorts.length % 2 != 0) {
                    throw new IllegalArgumentException("Emulators and ports must both be specified alternating");
                }

                try {
                    for (int i = 0; i < emulatorsAndPorts.length; i += 2) {
                        var emulator = (Emulator) emulatorsAndPorts[i];
                        var port = (Integer) emulatorsAndPorts[i + 1];
                        withEmulatorOnFixedPort(emulator, port);
                    }
                } catch (ClassCastException e) {
                    throw new IllegalArgumentException("Emulators and ports must be specified alternating");
                }

                return this;
            }

            /**
             * Finish the firebase configuration
             *
             * @return The primary builder
             */
            public Builder done() {
                Builder.this.firebaseConfig = new FirebaseConfig(
                        hostingConfig,
                        storageConfig,
                        firestoreConfig,
                        functionsConfig,
                        services);
                Builder.this.customFirebaseJson = null;

                return Builder.this;
            }
        }
    }

    /**
     * Interface to implement support for specific Web frameworks, to match the support Firebase has for these.
     */
    interface WebFramework {

        /**
         * Name of the framework.
         */
        String name();

        /**
         * Returns true if the usage of the framework was detected.
         */
        boolean detected();

        /**
         * Apply the needed changes to the docker file
         *
         * @param builder The docker file builder
         */
        void apply(DockerfileBuilder builder);

        /**
         * Container-internal ports that need to be published to the Docker host directly, in addition to the
         * configured emulators. Frameworks whose dev server is reached directly by the browser (e.g. for
         * hot-reload websocket connections that bypass the Hosting emulator's proxy) should override this.
         */
        default Set<Integer> additionalExposedPorts() {
            return Set.of();
        }
    }

    private final FirebaseConfig firebaseConfig;
    private final Map<Emulator, ExposedPort> services;
    private final Set<Integer> additionalExposedPorts;
    private final Optional<Integer> viteHmrPort;
    private final boolean followStdOut;
    private final boolean followStdErr;
    private final Consumer<FirebaseEmulatorContainer> afterStart;
    private final boolean useSharedNetwork;
    private String hostName = "localhost";

    /**
     * Create the builder for the emulator container
     *
     * @return The builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a new Firebase Emulator container
     *
     * @param emulatorConfig The generic configuration of the firebase emulators
     */
    public FirebaseEmulatorContainer(EmulatorConfig emulatorConfig) {
        this(new FirebaseDockerBuilder(emulatorConfig), emulatorConfig);
    }

    private FirebaseEmulatorContainer(FirebaseDockerBuilder dockerBuilder, EmulatorConfig emulatorConfig) {
        super(dockerBuilder.build());

        this.firebaseConfig = emulatorConfig.firebaseConfig();
        this.services = firebaseConfig.services;
        this.additionalExposedPorts = dockerBuilder.additionalExposedPorts();
        this.viteHmrPort = dockerBuilder.viteHmrPort();
        this.followStdOut = emulatorConfig.dockerConfig().followStdOut();
        this.followStdErr = emulatorConfig.dockerConfig().followStdErr();
        this.afterStart = emulatorConfig.dockerConfig().afterStart();
        this.useSharedNetwork = emulatorConfig.dockerConfig().useSharedNetwork();

        // Configure host.docker.internal for non-shared network mode, so that the container can reach the host machine
        // This needed as e.g. hosting needs to reach the host machine for API calls. Linux doesn't have
        // host.docker.internal by default, so we add it here.
        if (!useSharedNetwork) {
            withExtraHost("host.docker.internal", "host-gateway");
        }

        emulatorConfig.cliArguments().emulatorData().ifPresent(path -> {
            // https://firebase.google.com/docs/emulator-suite/install_and_configure#export_and_import_emulator_data
            // Mount the volume to the specified path
            this.withFileSystemBind(path.toAbsolutePath().toString(), EMULATOR_DATA_PATH, BindMode.READ_WRITE);
        });

        if (this.services.containsKey(Emulator.FIREBASE_HOSTING)) {
            var hostingPath = hostHostingPath(emulatorConfig);

            LOGGER.debug("Mounting {} to the container hosting path", hostingPath);

            // Mount volume for static hosting content
            this.withFileSystemBind(hostingPath.toString(), containerHostingPath(emulatorConfig), BindMode.READ_WRITE);
        }

        if (this.services.containsKey(Emulator.CLOUD_FUNCTIONS)) {
            var functionsPath = emulatorConfig
                    .firebaseConfig()
                    .functionsConfig()
                    .functionsPath()
                    .map(Path::toString)
                    .orElse(new File(FirebaseJsonBuilder.FIREBASE_FUNCTIONS_SUBPATH).getAbsolutePath());

            LOGGER.debug("Mounting {} to the container functions sources path", functionsPath);

            // Mount volume for functions
            this.withFileSystemBind(functionsPath, containerFunctionsPath(emulatorConfig), BindMode.READ_WRITE);
        }
    }

    /**
     * The local (host machine) directory holding the hosting content, which gets bind-mounted into the
     * container. This is where {@link WebFramework} detection looks for framework-specific files, since the
     * container's own filesystem doesn't have the hosting content available until the volume is mounted at
     * container startup. Prefers {@link HostingConfig#hostingOverride} over {@link HostingConfig#hostingContentDir}
     * -- see {@link HostingConfig}'s own doc for why the two are kept separate.
     */
    private static Path hostHostingPath(EmulatorConfig emulatorConfig) {
        var hostingConfig = emulatorConfig.firebaseConfig().hostingConfig();
        return hostingConfig.hostingOverride()
                .or(hostingConfig::hostingContentDir)
                .orElseGet(() -> new File(FirebaseJsonBuilder.FIREBASE_HOSTING_SUBPATH).getAbsoluteFile().toPath());
    }

    static String containerHostingPath(EmulatorConfig emulatorConfig) {
        var hostingPath = relativizeToFirebaseJson(
                emulatorConfig.firebaseConfig().hostingConfig().hostingContentDir(),
                emulatorConfig);

        String containerHostingPath;
        if (hostingPath.isPresent()) {
            var path = hostingPath.get();
            if (path.isAbsolute()) {
                containerHostingPath = FIREBASE_HOSTING_PATH;
            } else {
                containerHostingPath = FIREBASE_ROOT + "/" + hostingPath.get();
            }
        } else {
            containerHostingPath = FIREBASE_HOSTING_PATH;
        }

        LOGGER.debug("Container hosting path is {}", containerHostingPath);

        return containerHostingPath;
    }

    static String containerFunctionsPath(EmulatorConfig emulatorConfig) {
        var functionsPath = relativizeToFirebaseJson(
                emulatorConfig.firebaseConfig().functionsConfig().functionsPath(),
                emulatorConfig);

        var containerFunctionsPath = FIREBASE_ROOT + "/" + functionsPath
                .map(Path::toString)
                .orElse(FirebaseJsonBuilder.FIREBASE_FUNCTIONS_SUBPATH);

        LOGGER.debug("Container functions path is {}", containerFunctionsPath);

        return containerFunctionsPath;
    }

    private static Optional<Path> relativizeToFirebaseJson(Optional<Path> filePath, EmulatorConfig emulatorConfig) {
        if (emulatorConfig.customFirebaseJson().isPresent()) {
            var firebaseJsonFile = emulatorConfig.customFirebaseJson().get();
            var nameCount = firebaseJsonFile.getParent() == null ? 0 : firebaseJsonFile.getParent().getNameCount();

            var result = filePath.map(path -> path.subpath(nameCount, path.getNameCount()));

            LOGGER.debug("Resolved path to be {} relative to the firebase.json file", result);

            return result;
        } else {
            return filePath;
        }
    }

    private static class FirebaseDockerBuilder {

        private final WebFramework[] webFrameworks;
        private final Set<Integer> additionalExposedPorts = new LinkedHashSet<>();
        private Integer detectedViteHmrPort;

        private final ImageFromDockerfile result;

        private final EmulatorConfig emulatorConfig;
        private final Map<Emulator, ExposedPort> devServices;

        private DockerfileBuilder dockerBuilder;
        private Path tempBuildResourceDir;
        private final String firebaseVersion;

        public FirebaseDockerBuilder(EmulatorConfig emulatorConfig) {
            this.devServices = emulatorConfig.firebaseConfig().services;
            this.emulatorConfig = emulatorConfig;
            this.webFrameworks = isEmulatorEnabled(Emulator.FIREBASE_HOSTING)
                    ? new WebFramework[] { new ViteWebFramework(
                            hostHostingPath(emulatorConfig),
                            emulatorConfig.firebaseConfig().hostingConfig().viteHmrPort()
                                    .orElse(ViteWebFramework.DEFAULT_HMR_PORT)) }
                    : new WebFramework[0];

            LOGGER.debug("Loaded emulator config {}", this.emulatorConfig);

            try {
                var resolver = new FirebaseVersionResolver();
                firebaseVersion = resolver.resolveVersion(emulatorConfig.firebaseVersion());

                LOGGER.info("Resolved firebase-tools version: {}", firebaseVersion);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to resolve firebase version for base image", e);
            }

            buildBaseImageIfNeeded();

            this.result = new ImageFromDockerfile(IMAGE_NAME, false)
                    .withDockerfileFromBuilder(builder -> this.dockerBuilder = builder);
        }

        public ImageFromDockerfile build() {
            this.validateConfiguration();

            this.configureBaseImage();
            this.authenticateToFirebase();
            this.setupJavaToolOptions();
            this.setupExperiments();
            this.setupDataImportExport();
            this.setupHosting();
            this.setupFunctions();

            this.addFirebaseJson();
            this.includeFirestoreFiles();
            this.includeStorageFiles();
            this.includeAdditionalEnvironmentVariables();
            this.checkForSupportedWebFrameworks();
            this.runExecutable();

            return result;
        }

        private void buildBaseImageIfNeeded() {
            LOGGER.debug("Checking if we need to build a new base image for the Firebase dev service image");
            if (!baseImageExists()) {
                LOGGER.debug("No base image found to use for Firebase DevService. Building new image");

                var baseDockerFile = buildResource("Dockerfile.base");

                var baseImageName = emulatorConfig.dockerConfig().imageName();
                var user = dockerUser();
                var group = dockerGroup();

                LOGGER.debug("Using base image {}", baseImageName);
                LOGGER.debug("Running as {} : {}", user, group);
                LOGGER.debug("Installing firebase version: {}", firebaseVersion);

                var baseImage = new ImageFromDockerfile(baseImageName(), false)
                        .withDockerfile(baseDockerFile)
                        .withFileFromPath("user-add.sh", buildResource("user-add.sh"))
                        .withBuildArg("BASE_IMAGE", baseImageName)
                        .withBuildArg("USER_ID", "" + user)
                        .withBuildArg("GROUP_ID", "" + group)
                        .withBuildArg("FIREBASE_VERSION", firebaseVersion);

                baseImage.get();
                this.dockerBuilder = null;
            } else {
                LOGGER.debug("Base image already exists. Using the cached version");
            }
        }

        private Path buildResource(String filePath) {
            var cl = Thread.currentThread().getContextClassLoader();
            var resourcePath = getClass().getPackageName().replace('.', '/') + "/" + filePath;
            LOGGER.debug("Including resource from resource {}", resourcePath);

            Path path = Path.of(filePath);

            try (var resource = cl.getResourceAsStream(resourcePath)) {
                if (resource == null) {
                    throw new IllegalStateException("Resource not found: " + filePath);
                }

                File tempFile = new File(temporaryBuildResourceDir().toFile(), path.getFileName().toString());
                tempFile.deleteOnExit();

                Files.copy(resource, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

                LOGGER.debug("Including {} from temporary directory {}", filePath, tempFile.toPath());

                return tempFile.toPath();
            } catch (IOException e) {
                throw new IllegalStateException("Resource not found: " + path, e);
            }
        }

        private Path temporaryBuildResourceDir() throws IOException {
            if (tempBuildResourceDir == null) {
                tempBuildResourceDir = Files.createTempDirectory("firebase");
                tempBuildResourceDir.toFile().deleteOnExit();
            }
            return tempBuildResourceDir;
        }

        private static final String BASE_IMAGE_NAME = "localhost/testcontainers/firebase-base";

        private boolean baseImageExists() {
            // Don't autoclose the global docker client
            DockerClient dockerClient = DockerClientFactory.instance().client();
            var images = dockerClient
                    .listImagesCmd()
                    .withReferenceFilter(baseImageName())
                    .exec();

            return !images.isEmpty();
        }

        private String baseImageName() {
            return BASE_IMAGE_NAME + ":" + firebaseVersion;
        }

        private void validateConfiguration() {
            if (isEmulatorEnabled(Emulator.AUTHENTICATION) && emulatorConfig.cliArguments().projectId().isEmpty()) {
                throw new IllegalStateException("Can't create Firebase Auth emulator. Google Project id is required");
            }

            if (isEmulatorEnabled(Emulator.EMULATOR_SUITE_UI)) {
                if (!isEmulatorEnabled(Emulator.EMULATOR_HUB)) {
                    LOGGER.info(
                            "Firebase Emulator UI is enabled, but no Hub port is specified. You will not be able to use the Hub API ");
                }

                if (!isEmulatorEnabled(Emulator.LOGGING)) {
                    LOGGER.info(
                            "Firebase Emulator UI is enabled, but no Logging port is specified. You will not be able to see the logging ");
                }

                if (isEmulatorEnabled(Emulator.CLOUD_FIRESTORE)) {
                    if (!isEmulatorEnabled(Emulator.CLOUD_FIRESTORE_WS)) {
                        LOGGER.warn("Firebase Firestore Emulator and Emulator UI are enabled but no Firestore Websocket " +
                                "port is specified. You will not be able to use the Firestore UI");
                    }
                }
            }

            if (emulatorConfig.customFirebaseJson.isPresent()) {
                var hostingDir = emulatorConfig.firebaseConfig.hostingConfig.hostingContentDir;

                var hostingDirIsAbsolute = hostingDir
                        .map(Path::isAbsolute)
                        .orElse(false);

                LOGGER.debug("Checking if path {} is absolute --> {}", hostingDir, hostingDirIsAbsolute);

                if (hostingDirIsAbsolute) {
                    throw new IllegalStateException(
                            "When using a custom firebase.json, the hosting path must be relative to the firebase.json file");
                }

                var firebasePath = emulatorConfig.customFirebaseJson.get().toAbsolutePath().getParent();

                var hostingDirIsChildOfFirebaseJsonParent = hostingDir
                        .map(Path::toAbsolutePath)
                        .map(h -> h.startsWith(firebasePath))
                        .orElse(true);

                LOGGER.debug("Checking if the hosting path {} is relative to the firebase.json file --> {}", hostingDir,
                        hostingDirIsChildOfFirebaseJsonParent);

                if (!hostingDirIsChildOfFirebaseJsonParent) {
                    throw new IllegalStateException(
                            "When using a custom firebase.json, the hosting path must be in the same subtree as the firebase.json file");
                }
            }

            if (emulatorConfig.firebaseConfig.functionsConfig.functionsPath.isPresent()) {
                var functionsDir = emulatorConfig.firebaseConfig.functionsConfig.functionsPath;
                var functionsDirIsAbsolute = functionsDir
                        .map(Path::isAbsolute)
                        .orElse(false);

                LOGGER.debug("Checking if the functions sources dir {} is absolute --> {}", functionsDir,
                        functionsDirIsAbsolute);

                if (functionsDirIsAbsolute) {
                    throw new IllegalStateException("Functions path cannot be absolute");
                }
            }

            if (emulatorConfig.customFirebaseJson.isPresent()) {
                try {
                    new CustomFirebaseConfigReader()
                            .validateEmulatorHosts(emulatorConfig.customFirebaseJson.get());
                } catch (IOException e) {
                    throw new IllegalStateException("Failed to validate emulator hosts in custom firebase.json", e);
                }
            }
        }

        private void configureBaseImage() {
            dockerBuilder.from(baseImageName());
        }

        private void authenticateToFirebase() {
            emulatorConfig.cliArguments().token().ifPresent(
                    token -> dockerBuilder.env("FIREBASE_TOKEN", token));
        }

        private void setupJavaToolOptions() {
            emulatorConfig.cliArguments().javaToolOptions().ifPresent(
                    toolOptions -> dockerBuilder.env("JAVA_TOOL_OPTIONS", toolOptions));
        }

        private void setupExperiments() {
            emulatorConfig.cliArguments.experiments().ifPresent(
                    experimentsSet -> {
                        var experiments = String.join(",", experimentsSet);
                        LOGGER.debug("Firebase experiments found, enabling experiments: {}", experiments);
                        dockerBuilder.env("FIREBASE_CLI_EXPERIMENTS", String.join(",", experiments));
                    });
        }

        private void addFirebaseJson() {
            /*
             * Workaround for https://github.com/firebase/firebase-tools/issues/5903#issuecomment-1568239576
             *
             * Remove the conditional and just set FIREBASE_ROOT as workdir once the upstream bug is fixed.
             */
            if (isEmulatorEnabled(Emulator.FIREBASE_HOSTING)) {
                var hostingPath = containerHostingPath(emulatorConfig);

                LOGGER.debug(
                        "Hosting emulator detected. Setting workdir to {} as a workaround for an upstream bug in firebase-tools",
                        hostingPath);

                dockerBuilder.workDir(hostingPath);
            } else {
                LOGGER.debug("No hosting emulator detected. Using default workdir");
                dockerBuilder.workDir(FIREBASE_ROOT);
            }
            /*
             * Workaround ends <-- https://github.com/firebase/firebase-tools/issues/5903#issuecomment-1568239576
             */

            emulatorConfig.customFirebaseJson().ifPresentOrElse(
                    this::includeCustomFirebaseJson,
                    this::generateFirebaseJson);

            this.dockerBuilder.add("firebase.json", FIREBASE_ROOT + "/firebase.json");
        }

        private void includeCustomFirebaseJson(Path customFilePath) {
            this.result.withFileFromPath(
                    "firebase.json",
                    customFilePath);
        }

        private void includeFirestoreFiles() {
            emulatorConfig.firebaseConfig().firestoreConfig.rulesFile.ifPresent(rulesFile -> {
                this.dockerBuilder.add("firestore.rules", FIREBASE_ROOT + "/firestore.rules");
                this.result.withFileFromPath("firestore.rules", rulesFile);
            });

            emulatorConfig.firebaseConfig().firestoreConfig.indexesFile.ifPresent(indexesFile -> {
                this.dockerBuilder.add("firestore.indexes.json", FIREBASE_ROOT + "/firestore.indexes.json");
                this.result.withFileFromPath("firestore.indexes.json", indexesFile);
            });
        }

        private void includeStorageFiles() {
            emulatorConfig.firebaseConfig().storageConfig.rulesFile.ifPresent(rulesFile -> {
                this.dockerBuilder.add("storage.rules", FIREBASE_ROOT + "/storage.rules");
                this.result.withFileFromPath("storage.rules", rulesFile);
            });
        }

        private void generateFirebaseJson() {
            var firebaseJsonBuilder = new FirebaseJsonBuilder(this.emulatorConfig);
            String firebaseJson;
            try {
                firebaseJson = firebaseJsonBuilder.buildFirebaseConfig();
            } catch (IOException e) {
                throw new IllegalStateException("Failed to generate firebase.json file", e);
            }

            this.result.withFileFromString("firebase.json", firebaseJson);
        }

        private void setupDataImportExport() {
            emulatorConfig.cliArguments().emulatorData().ifPresent(
                    emulator -> this.dockerBuilder.volume(EMULATOR_DATA_PATH));
        }

        private void setupHosting() {
            // Specify public directory if hosting is enabled
            if (emulatorConfig.firebaseConfig().hostingConfig().hostingContentDir().isPresent()) {
                this.dockerBuilder.run("mkdir -p " + containerHostingPath(emulatorConfig));
                this.dockerBuilder.volume(containerHostingPath(emulatorConfig));
            }
        }

        private void setupFunctions() {
            if (emulatorConfig.firebaseConfig().functionsConfig().functionsPath.isPresent()) {
                this.dockerBuilder.run("mkdir -p " + containerFunctionsPath(emulatorConfig));
                this.dockerBuilder.volume(containerFunctionsPath(emulatorConfig));
            }
        }

        private void includeAdditionalEnvironmentVariables() {
            LOGGER.debug("Adding additional environment variables in firebase-tools image");

            emulatorConfig.dockerConfig().envVars().forEach((key, value) -> {
                LOGGER.debug("Adding environment variable {} = {}", key, value);
                dockerBuilder.env(key, value);
            });
        }

        private void checkForSupportedWebFrameworks() {
            LOGGER.info("Checking for additional web frameworks which may be enabled");
            Arrays.stream(webFrameworks).forEach(framework -> {
                if (framework.detected()) {
                    LOGGER.info("Detected web framework {}. Applying configuration", framework.name());
                    framework.apply(dockerBuilder);
                    additionalExposedPorts.addAll(framework.additionalExposedPorts());

                    if (framework instanceof ViteWebFramework vite) {
                        detectedViteHmrPort = vite.hmrPort();
                    }
                }
            });
        }

        Set<Integer> additionalExposedPorts() {
            return additionalExposedPorts;
        }

        Optional<Integer> viteHmrPort() {
            return Optional.ofNullable(detectedViteHmrPort);
        }

        private void runExecutable() {
            List<String> arguments = new ArrayList<>();

            arguments.add("emulators:start");
            arguments.add("--config");
            arguments.add(FIREBASE_ROOT + "/firebase.json");

            emulatorConfig.cliArguments().projectId()
                    .map(id -> "--project")
                    .ifPresent(arguments::add);

            emulatorConfig.cliArguments().projectId()
                    .ifPresent(arguments::add);

            if (emulatorConfig.cliArguments().debug) {
                arguments.add("--debug");
            }

            if (emulatorConfig.cliArguments().importExport.isDoImport()) {
                LOGGER.debug("Import requested. Importing data on startup");

                emulatorConfig
                        .cliArguments()
                        .emulatorData()
                        .map(path -> "--import")
                        .ifPresent(arguments::add);

                /*
                 * We write the data to a subdirectory of the mount point. The firebase emulator tries to remove and
                 * recreate the mount-point directory, which will obviously fail. By using a subdirectory, export succeeds.
                 */
                emulatorConfig
                        .cliArguments()
                        .emulatorData()
                        .map(path -> EMULATOR_EXPORT_PATH)
                        .ifPresent(arguments::add);
            }

            if (emulatorConfig.cliArguments().importExport.isDoExport()) {
                LOGGER.debug("Export requested. Saving data on exit");

                emulatorConfig
                        .cliArguments()
                        .emulatorData()
                        .map(path -> "--export-on-exit")
                        .ifPresent(arguments::add);

                /*
                 * We write the data to a subdirectory of the mount point. The firebase emulator tries to remove and
                 * recreate the mount-point directory, which will obviously fail. By using a subdirectory, export succeeds.
                 */
                emulatorConfig
                        .cliArguments()
                        .emulatorData()
                        .map(path -> EMULATOR_EXPORT_PATH)
                        .ifPresent(arguments::add);
            }

            dockerBuilder.entryPoint(new String[] { "/usr/local/bin/firebase" });
            dockerBuilder.cmd(arguments.toArray(new String[0]));
        }

        private boolean isEmulatorEnabled(Emulator emulator) {
            return this.devServices.containsKey(emulator);
        }

        private int dockerUser() {
            return emulatorConfig.dockerConfig().userId().orElse(1000);
        }

        private int dockerGroup() {
            return emulatorConfig.dockerConfig().groupId().orElse(1000);
        }

    }

    /**
     * Override start to handle logging redirection
     */
    @Override
    public void start() {
        super.start();

        if (followStdOut) {
            followOutput(this::writeToStdOut, OutputFrame.OutputType.STDOUT);
        }

        if (followStdErr) {
            followOutput(this::writeToStdErr, OutputFrame.OutputType.STDERR);
        }

        if (afterStart != null) {
            afterStart.accept(this);
        }
    }

    @Override
    public void stop() {
        /*
         * We override the way test containers stops the container. By default, test containers will send a
         * kill (SIGKILL) command instead of a stop (SIGTERM) command. This will kill the container instantly
         * and prevent firebase from writing the "--export-on-exit" data to the mounted directory.
         */
        LOGGER.debug("Requesting to stopping the container to give export a chance to finish");

        if (this.getContainerId() != null) {
            this.getDockerClient().stopContainerCmd(this.getContainerId()).exec();

            LOGGER.debug("Stopping abd removing the container");
        }

        super.stop();
    }

    @Override
    public void close() {
        LOGGER.debug("Emulator is being closed");

        this.stop();
    }

    /**
     * Configures the Pub/Sub emulator container.
     */
    @Override
    public void configure() {
        super.configure();

        // Always expose/bind ports to the host, even when running on a shared network. This allows the JVM
        // (which is not part of the Docker network) to keep reaching the emulators via localhost, while
        // containers on the shared network can additionally reach them via the network alias (see hostName).
        services.keySet()
                .forEach(emulator -> {
                    var exposedPort = services.get(emulator);
                    // Expose emulatorPort
                    if (exposedPort.isFixed()) {
                        addFixedExposedPort(exposedPort.fixedPort(), exposedPort.fixedPort());
                    } else {
                        addExposedPort(firebaseConfig.emulatorPort(emulator));
                    }
                });

        // Web framework dev servers (e.g. Vite) are reached directly by the browser for hot-reload websocket
        // connections, bypassing the Hosting emulator's proxy, so they need a host-reachable port regardless
        // of shared-network mode. Published on the same port number inside and outside the container, since
        // that's the port the dev server's client-side code will try to reconnect to.
        additionalExposedPorts.forEach(port -> addFixedExposedPort(port, port));

        waitingFor(Wait.forLogMessage(".*✔  All emulators ready! It is now safe to connect your app.*", 1));
    }

    public void setupSharedNetworkHost(String hostName) {
        this.hostName = hostName;
    }

    /**
     * Return the TCP port an emulator is listening on.
     *
     * @param emulator The emulator
     * @return The TCP Port
     */
    public Integer containerEmulatorPort(Emulator emulator) {
        if (useSharedNetwork) {
            return firebaseConfig.emulatorPort(emulator);
        }
        return hostMappedPort(emulator);
    }

    /**
     * Return the host-mapped TCP port an emulator is reachable on from the Docker host, regardless of whether
     * the container is also running on a shared network. Since ports are always exposed to the host (see
     * {@link #configure()}), this is always backed by a real port mapping.
     *
     * @param emulator The emulator
     * @return The host-mapped TCP port
     */
    public Integer hostMappedPort(Emulator emulator) {
        var exposedPort = services.get(emulator);
        return exposedPort.isFixed() ? exposedPort.fixedPort() : getMappedPort(firebaseConfig.emulatorPort(emulator));
    }

    /**
     * Return the url an emulator is listening on, addressed by its shared-network alias. Only resolvable by
     * other containers attached to the same shared network (see {@link #setupSharedNetworkHost(String)}).
     *
     * @param emulator The emulator
     * @return The url
     */
    public String containerEmulatorUrl(Emulator emulator) {
        return withHttpPrefixIfNeeded(emulator, this.hostName + ":" + containerEmulatorPort(emulator));
    }

    /**
     * Return the url an emulator is reachable on from the Docker host (i.e. {@code localhost:<mappedPort>}),
     * usable by the JVM running the Quarkus application even when the container is also attached to a shared
     * network.
     *
     * @param emulator The emulator
     * @return The host url
     */
    public String hostEmulatorUrl(Emulator emulator) {
        return withHttpPrefixIfNeeded(emulator, this.getHost() + ":" + hostMappedPort(emulator));
    }

    /**
     * Some emulators (Realtime Database, Cloud Storage, the Emulator Suite UI) are only usable as an HTTP
     * endpoint; the others are plain {@code host:port} pairs consumed by gRPC/REST clients. Both
     * {@link #hostEmulatorUrl(Emulator)} and callers building an equivalent URL for a different host (e.g. the
     * {@code host.testcontainers.internal} ambassador) should go through this helper to stay consistent.
     *
     * @param emulator The emulator the endpoint is for
     * @param authority The {@code host:port} pair to prefix
     * @return {@code authority}, prefixed with {@code http://} if the emulator needs it
     */
    public static String withHttpPrefixIfNeeded(Emulator emulator, String authority) {
        if (emulator == Emulator.REALTIME_DATABASE || emulator == Emulator.CLOUD_STORAGE
                || emulator == Emulator.EMULATOR_SUITE_UI) {
            return "http://" + authority;
        }
        return authority;
    }

    /**
     * Get the various endpoints for the emulators, as reachable from the JVM running the Quarkus application
     * (i.e. {@code localhost:<mappedPort>}, even when the container is also attached to a shared network).
     * The map values are in the form of a string "host:port".
     *
     * @return A map {@link Emulator} -> {@link String} of host-reachable emulator endpoints.
     */
    public Map<Emulator, String> hostEmulatorUrls() {
        return services.keySet()
                .stream()
                .collect(Collectors.toMap(
                        e -> e,
                        this::hostEmulatorUrl));
    }

    /**
     * Get the urls on which the emulators are running.
     *
     * @return A map {@link Emulator} -> {@link String} indicating the host and TCP port the emulator is running on.
     */
    public Map<Emulator, String> containerEmulatorUrls() {
        return services.keySet()
                .stream()
                .collect(Collectors.toMap(
                        e -> e,
                        this::containerEmulatorUrl));
    }

    /**
     * The port Vite's dev server (and therefore its HMR client) is actually published on, published on the same
     * port number inside and outside the container (see {@link ViteWebFramework}). Empty unless a Vite-based
     * hosting project was detected.
     *
     * @return The resolved Vite HMR port, or empty if no Vite project was detected
     */
    public Optional<Integer> viteHmrPort() {
        return viteHmrPort;
    }

    private void writeToStdOut(OutputFrame frame) {
        writeOutputFrame(frame, Level.INFO);
    }

    private void writeToStdErr(OutputFrame frame) {
        writeOutputFrame(frame, Level.ERROR);
    }

    private void writeOutputFrame(OutputFrame frame, Level level) {
        LOGGER.atLevel(level).log(frame.getUtf8StringWithoutLineEnding());
    }

}
