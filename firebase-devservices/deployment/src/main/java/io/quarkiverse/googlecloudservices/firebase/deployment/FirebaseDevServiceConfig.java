package io.quarkiverse.googlecloudservices.firebase.deployment;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.quarkiverse.googlecloudservices.firebase.deployment.testcontainers.FirebaseEmulatorContainer;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Root configuration class for Google Cloud Firebase that operates at build time.
 * This class provides a nested structure for configuration, including
 * a separate group for the development service configuration.
 * <p>
 * Here is an example of how to configure these properties:
 * <p>
 *
 * <pre>
 * quarkus.google.cloud.firebase.devservice.enabled = true
 * quarkus.google.cloud.pubsub.devservice.image-name = gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators # optional
 * quarkus.google.cloud.pubsub.devservice.emulatorPort = 8085 # optional
 * </pre>
 */
@ConfigMapping(prefix = "quarkus.google.cloud.devservices")
@ConfigRoot
public interface FirebaseDevServiceConfig {

    /**
     * Configure the Firebase-based services
     */
    Firebase firebase();

    /**
     * Configuration for the Functions emulator
     */
    FunctionsDevService functions();

    /**
     * Configuration for the Google Cloud PubSub emulator
     */
    GenericDevService pubsub();

    /**
     * Configuration for the storage emulator
     */
    StorageDevService storage();

    interface Firebase {

        /**
         * Indicates to use the dev service for Firebase. The default value is true. This indicator is used
         * to detect the Firebase DevService and disable the DevServices for extensions which conflict with the
         * Firebase DevService.
         */
        @WithDefault("true")
        boolean preferFirebaseDevServices();

        /**
         * Configuration for the firebase emulator devservice. This is the generic configuration for the firebase
         * emulator. THe specifics are handled in each of the other dev services.
         */
        Emulator emulator();

        /**
         * Configuration for the firebase auth emulator
         */
        GenericDevService auth();

        /**
         * Configure Firebase Hosting
         */
        HostingDevService hosting();

        /**
         * Configuration for the realtime database emulator
         */
        GenericDevService database();

        /**
         * Configure the firestore
         */
        FirestoreDevService firestore();

        interface Emulator {

            /**
             * The version of the firebase tools to use. Default is to auto-detect it from a package.json file
             * or else use the version this extension is tested with.
             */
            Optional<String> firebaseVersion();

            /**
             * Docker specific settings
             */
            Docker docker();

            /**
             * The ClI settings
             */
            Cli cli();

            /**
             * Indicate to use a custom firebase.json file instead of the automatically generated one. The custom
             * firebase.json file MUST include a setting of
             *
             * <pre>
             * "host" : "0.0.0.0"
             * </pre>
             *
             * to ensure the ports of the
             * emulator are exposed correctly at the docker container level.
             * <p>
             * See the section on Custom Firebase Json in the docs for more info.
             */
            Optional<String> customFirebaseJson();

            /**
             * Settings for the emulator UI
             */
            UI ui();

            /**
             * Whether to expose the emulator's ports to companion containers this JVM starts via Testcontainers
             * (e.g. a Playwright browser container), reachable via the {@code host.testcontainers.internal}
             * ambassador hostname. Starts one small extra ambassador container (shared across the whole JVM, so
             * this doesn't add up if other Dev Services already use it). Disable this if your tests never need a
             * companion container to reach the emulator this way.
             */
            @WithDefault("true")
            boolean exposeToCompanionContainers();

            /**
             * Indicates if the Firebase emulator managed by Dev Services is shared.
             * When shared, Quarkus looks for running containers using label-based service discovery.
             * If a matching container is found, it is used, and so a second one is not started.
             * Otherwise, Dev Services starts a new container.
             * <p>
             * The discovery uses the {@code quarkus-dev-service-google-cloud-firebase} label.
             * The value is configured using the {@code service-name} property.
             * <p>
             * Container sharing is only used in dev mode, and is not used when a shared Docker network is required.
             */
            @WithDefault("true")
            boolean shared();

            /**
             * The value of the {@code quarkus-dev-service-google-cloud-firebase} label attached to the started
             * container. This property is used when {@code shared} is set to {@code true}.
             * In this case, before starting a container, Dev Services looks for a container with the
             * {@code quarkus-dev-service-google-cloud-firebase} label set to the configured value.
             * If found, it will use this container instead of starting a new one.
             * Otherwise, it starts a new container with the {@code quarkus-dev-service-google-cloud-firebase}
             * label set to the specified value.
             */
            @WithDefault("firebase")
            String serviceName();

            interface Docker {
                /**
                 * Sets the Docker image name for the Google Cloud SDK.
                 * This image is used to emulate the Pub/Sub service in the development environment.
                 * The default value is 'node:22-alpine'.
                 * <p>
                 * See also the documentation on Custom Docker images for more info about this image.
                 */
                @WithDefault(FirebaseEmulatorContainer.DEFAULT_IMAGE_NAME)
                String imageName();

                /**
                 * Id of the docker user to run the firebase executable. This is needed in environments where Docker
                 * does not perform a mapping to the user running Docker. In a Docker Desktop setup, Docker
                 * automatically performs this mapping and the data written by the emulator can be read by the user
                 * running the build. This is not the case in a regular (non-Desktop) setup,
                 * so you may need to set the user id and {@link #dockerGroup()}. This option is often needed in CI
                 * environments.
                 */
                Optional<Integer> dockerUser();

                /**
                 * Id of the group to which the {@link #dockerUser()} belongs.
                 */
                Optional<Integer> dockerGroup();

                /**
                 * Try to read the {@link #dockerUser()} from an environment variable
                 */
                Optional<String> dockerUserEnv();

                /**
                 * Try to read the {@link #dockerGroup()} from an environment variable
                 */
                Optional<String> dockerGroupEnv();

                /**
                 * Automatically try to detect the {@link #dockerUser()} and {@link #dockerGroup()} based on the
                 * current user. This is the default. Note that this setting is overridden by any of the previous ways
                 * to set the uid/gid.
                 */
                @WithDefault("true")
                boolean autoDetectUserAndGroup();

                /**
                 * Pipe Stdout of the container to the Quarkus logging
                 */
                Optional<Boolean> followStdOut();

                /**
                 * Pipe Stedd of the container to the Quarkus logging
                 */
                Optional<Boolean> followStdErr();

                /**
                 * List of additional environment variables and values which can be passed into the docker image. These
                 * variables can be picked up by some webframeworks or functions (see the firebase documentation).
                 * This feature can e.g. be used to pass in for example the port the Quarkus application is exposing.
                 */
                Map<String, String> envVars();

            }

            /**
             * Configuration options related to the Firebase emulators CLI
             */
            interface Cli {
                /**
                 * The token to use for firebase authentication. Run `firebase login:ci` locally to get a new token. This
                 * option is mandatory if you use firebase hosting.
                 */
                Optional<String> token();

                /**
                 * Sets the JAVA tool options for emulators based on the Java runtime environment like -Xmx.
                 * See also
                 * <a href=
                 * "https://firebase.google.com/docs/emulator-suite/install_and_configure#specifying_java_options">here</a>
                 */
                Optional<String> javaToolOptions();

                /**
                 * Allow to import and export data. Specify a path relative to the current working directory of the executable
                 * (for most unit tests, this is the root of the build directory) to be used for import and export of emulator
                 * data. The data will be written to a subdirectory called "emulator-data" of this directory.
                 * See also <a href=
                 * "https://firebase.google.com/docs/emulator-suite/install_and_configure#export_and_import_emulator_data">here</a>
                 */
                Optional<String> emulatorData();

                /**
                 * Indicate whether to import, export or both the data specified in {@link #emulatorData()}
                 */
                Optional<FirebaseEmulatorContainer.ImportExport> importExport();

                /**
                 * Indicates the set of experimental features from firebase to enable (using the firebase experiment:enable
                 * command line option).
                 */
                Optional<Set<String>> experiments();

                /**
                 * Enable firebase emulators debugging.
                 */
                Optional<Boolean> debug();

            }

            interface UI extends GenericDevService {

                /**
                 * Indicates whether the service should be enabled or not.
                 * The default value is 'false'.
                 */
                @WithDefault("true")
                @Override
                boolean enabled();

                /**
                 * Port on which to expose the logging endpoint port. This is needed in case you want to view the logging
                 * via the Emulator UI.
                 */
                Optional<Integer> loggingPort();

                /**
                 * Port on which to expose the hub endpoint port. This is needed if you want to use the hub API of
                 * the Emulator UI.
                 */
                Optional<Integer> hubPort();
            }

        }

        interface HostingDevService extends GenericDevService {

            /**
             * Path to the hosting files. Takes precedence over a custom firebase.json's own
             * {@code hosting.public}/{@code hosting.source}, if
             * {@code quarkus.google.cloud.devservices.firebase.emulator.custom-firebase-json} is also set --
             * see the docs section on Custom Firebase JSON for why you may need this.
             */
            Optional<String> hostingPath();

            /**
             * Settings specific to a <a href="https://vite.dev">Vite</a>-based hosting project. Nested under its
             * own group (rather than flat properties on {@link HostingDevService}) so future Vite-specific settings
             * have a natural place to live.
             */
            Vite vite();

            interface Vite {
                /**
                 * The port the project's own Vite dev server is configured to listen on (the {@code server.port}
                 * setting in {@code vite.config.js}/{@code vite.config.ts}), and therefore also the port the
                 * browser's Vite HMR (hot module reload) client tries to reconnect on. Only relevant when the
                 * hosting directory is detected as a Vite project. Defaults to Vite's own default of 5173, which is
                 * what Firebase's emulator uses when it spawns the dev server without any {@code server.port}
                 * override present.
                 * <p>
                 * If your {@code vite.config} customizes {@code server.port}, set this to the same value so the
                 * emulator publishes the port the HMR client actually needs to reach. It's recommended to also set
                 * {@code server.strictPort: true} in {@code vite.config}, so Vite fails fast instead of silently
                 * picking a different port if this one turns out to be unavailable.
                 */
                Optional<Integer> hmrPort();
            }
        }

        /**
         * Extension for the Firestore dev service. This service can also configure the websocket port.
         */
        interface FirestoreDevService extends GenericDevService {

            /**
             * Port on which to expose the websocket port. This is needed in case the Firestore Emulator UI needs is
             * used.
             */
            Optional<Integer> websocketPort();

            /**
             * Path to the firestore.rules file.
             */
            Optional<String> rulesFile();

            /**
             * Path to the firestore.indexes.json file.
             */
            Optional<String> indexesFile();
        }
    }

    interface StorageDevService extends GenericDevService {

        /**
         * Path to the storage.rules file.
         */
        Optional<String> rulesFile();
    }

    interface FunctionsDevService extends GenericDevService {

        /**
         * Path to the functions source directory. Takes precedence over a custom firebase.json's own
         * {@code functions.source}, if {@code quarkus.google.cloud.devservices.firebase.emulator.custom-firebase-json}
         * is also set -- see the docs section on Custom Firebase JSON for why you may need this.
         */
        Optional<String> functionsPath();
    }

    /**
     * Internal interface representing a dev service for each of the different emulators part of the Firebase
     * platform.
     */
    interface GenericDevService {

        /**
         * Indicates whether the DevService should be enabled or not.
         * The default value is 'false'.
         */
        @WithDefault("false")
        boolean enabled();

        /**
         * Specifies the emulatorPort on which the service should run in the development environment. The default
         * is to expose the service on a random port.
         */
        Optional<Integer> emulatorPort();
    }

}
