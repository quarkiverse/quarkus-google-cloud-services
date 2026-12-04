package io.quarkiverse.googlecloudservices.pubsub.push;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;
import com.google.pubsub.v1.ProjectSubscriptionName;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Handles pubsub push requests in a Google Cloud (HTTP) function. Inject this bean in your
 * {@link com.google.cloud.functions.HttpFunction} and delegate the request to {@link #handle}.
 */
@ApplicationScoped
public class PubSubPushFunctionHandler {

    private static final Logger LOGGER = Logger.getLogger(PubSubPushFunctionHandler.class);

    @Inject
    MessageDispatcher dispatcher;

    @Inject
    TokenVerifier tokenVerifier;

    @Inject
    JsonMapper jsonMapper;

    @ConfigProperty(name = "quarkus.google.cloud.pubsub.push.verification-token")
    Optional<String> verificationToken;

    @ConfigProperty(name = "quarkus.google.cloud.pubsub.push.service-account-email")
    Optional<String> serviceAccountEmail;

    @ConfigProperty(name = "quarkus.google.cloud.pubsub.push.disable-authentication", defaultValue = "false")
    boolean disableAuthentication;

    @ConfigProperty(name = "quarkus.google.cloud.pubsub.push.functions.ack-timeout-seconds", defaultValue = "60")
    long ackTimeoutSeconds;

    /**
     * Authenticate the request and dispatch the message to the registered listener. The method returns after the
     * listener has acknowledged or rejected the message, as the response cannot be changed after a function returns.
     *
     * @param request The function request
     * @param response The function response
     * @throws IOException If the request cannot be read
     */
    public void handle(HttpRequest request, HttpResponse response) throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            response.setStatusCode(405);
            return;
        }

        var authenticator = new PushRequestAuthenticator(verificationToken,
                disableAuthentication ? ""
                        : serviceAccountEmail.orElseThrow(() -> new IllegalStateException(
                                "quarkus.google.cloud.pubsub.push.service-account-email is required")),
                tokenVerifier, disableAuthentication);
        var tokens = request.getQueryParameters()
                .getOrDefault(PubSubPushManager.VERIFICATION_TOKEN_NAME, List.of());
        if (!authenticator.isAuthorized(tokens, request.getFirstHeader("Authorization").orElse(null))) {
            response.setStatusCode(401);
            return;
        }

        PubSubMessageJson message;
        try {
            message = jsonMapper.readValue(request.getInputStream(), PubSubMessageJson.class);
            if (message == null || message.message() == null || message.message().data() == null
                    || !ProjectSubscriptionName.isParsableFrom(message.subscription())) {
                response.setStatusCode(400);
                return;
            }
        } catch (JacksonException e) {
            LOGGER.warn("Could not parse the pubsub push message", e);
            response.setStatusCode(400);
            return;
        }

        response.setStatusCode(dispatch(message));
    }

    private int dispatch(PubSubMessageJson message) {
        var status = new CompletableFuture<Integer>();
        dispatcher.dispatchMessageToListener(message, new MessageDispatcher.Response() {
            @Override
            public void ioError() {
                status.complete(400);
            }

            @Override
            public void discard() {
                status.complete(200);
            }

            @Override
            public void ack() {
                status.complete(200);
            }

            @Override
            public void nack() {
                status.complete(500);
            }
        });

        try {
            return status.get(ackTimeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 500;
        } catch (ExecutionException | TimeoutException e) {
            LOGGER.error("The pubsub message was not acknowledged in time", e);
            return 500;
        }
    }
}
