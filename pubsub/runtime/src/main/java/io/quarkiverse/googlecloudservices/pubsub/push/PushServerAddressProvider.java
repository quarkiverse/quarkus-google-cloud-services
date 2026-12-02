package io.quarkiverse.googlecloudservices.pubsub.push;

/**
 * Supplies the address on which the application receives push messages. This is implemented by the transport adapter
 * extensions, as only they know how the application is exposed over HTTP.
 */
public interface PushServerAddressProvider {

    /**
     * Resolve the scheme and port of the server receiving the push messages.
     *
     * @return The server address
     * @throws IllegalStateException If the address cannot be determined
     */
    ServerAddress serverAddress();

    /**
     * @param scheme The URL scheme, either http or https
     * @param port The port number
     */
    record ServerAddress(String scheme, int port) {
    }
}
