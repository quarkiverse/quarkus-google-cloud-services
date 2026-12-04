package io.quarkiverse.googlecloudservices.pubsub.push;

import java.util.Optional;

import org.jboss.logging.Logger;

import io.vertx.core.Handler;
import io.vertx.ext.web.RoutingContext;

/**
 * This filter perform authentication checks on Google PubSub push messages. For these messages, HTTP POST calls
 * are made on a specific endpoint using Google-Specific JWTs. This filter performs the checks as documented
 * <a href="https://cloud.google.com/pubsub/docs/authenticate-push-subscriptions">here</a> to validate the
 * calls originate from a PubSub subscription.
 * <p/>
 * No checks are performed for any other requests or in case the PubSub endpoint is not active.
 */
public class GooglePubSubAuthenticationHandler implements Handler<RoutingContext> {

    private static final Logger LOGGER = Logger.getLogger(GooglePubSubAuthenticationHandler.class);
    public static final String VERIFICATION_TOKEN_NAME = PubSubPushManager.VERIFICATION_TOKEN_NAME;

    private final String pubSubEndpoint;
    private final PushRequestAuthenticator authenticator;

    public GooglePubSubAuthenticationHandler(String pubSubEndpoint,
            Optional<String> verificationToken,
            String serviceAccountEmail,
            TokenVerifier verifier,
            boolean disableAuthentication) {

        this.pubSubEndpoint = pubSubEndpoint;
        this.authenticator = new PushRequestAuthenticator(verificationToken, serviceAccountEmail, verifier,
                disableAuthentication);
    }

    public void handle(RoutingContext rc) {
        LOGGER.debug("Checking for pubsub call");

        // Endpoint not configured, just move on
        if (pubSubEndpoint.isEmpty()) {
            LOGGER.trace("PubSub endpoint is empty, not checking authentication");
            rc.next();
            return;
        }

        // Not a Pubsub request, so ignore it and move on
        if (!rc.normalizedPath().startsWith(pubSubEndpoint)) {
            LOGGER.trace("Request was not targeted at PubSub endpoint, not checking authentication");
            rc.next();
            return;
        }

        LOGGER.debug("PubSub call detected, checking authentication");

        // Remove auth header (if any) to prevent MP-JWT from handling it, regardless of whether
        // this filter itself goes on to check it.
        var authorizationHeader = rc.request().headers().get("Authorization");
        rc.request().headers().remove("Authorization");

        if (authenticator.isAuthorized(rc.queryParam(VERIFICATION_TOKEN_NAME), authorizationHeader)) {
            rc.next();
        } else {
            rc.fail(401);
        }
    }
}
