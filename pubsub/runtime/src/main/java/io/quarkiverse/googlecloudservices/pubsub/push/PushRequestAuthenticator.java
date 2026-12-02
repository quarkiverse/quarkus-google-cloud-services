package io.quarkiverse.googlecloudservices.pubsub.push;

import java.util.List;
import java.util.Optional;

import org.jboss.logging.Logger;

import com.google.common.base.Strings;

/**
 * Transport independent authentication checks for Google PubSub push requests, as documented
 * <a href="https://cloud.google.com/pubsub/docs/authenticate-push-subscriptions">here</a>.
 */
public class PushRequestAuthenticator {

    private static final Logger LOGGER = Logger.getLogger(PushRequestAuthenticator.class);

    private final Optional<String> verificationToken;
    private final String serviceAccountEmail;
    private final TokenVerifier verifier;
    private final boolean disableAuthentication;

    public PushRequestAuthenticator(Optional<String> verificationToken,
            String serviceAccountEmail,
            TokenVerifier verifier,
            boolean disableAuthentication) {
        this.verificationToken = verificationToken;
        this.serviceAccountEmail = serviceAccountEmail;
        this.verifier = verifier;
        this.disableAuthentication = disableAuthentication;
    }

    /**
     * @param receivedTokens The values of the verification token query parameter
     * @param authorizationHeader The value of the Authorization header, may be null
     * @return Whether the request is allowed to be processed
     */
    public boolean isAuthorized(List<String> receivedTokens, String authorizationHeader) {
        if (verificationToken.isPresent()) {
            if (receivedTokens.size() != 1 || !verificationToken.get().equals(receivedTokens.get(0))) {
                LOGGER.warn("The request did not contain the required verification token, denying the pubsub message");
                return false;
            }
        } else {
            LOGGER.debug("No verification token configured, ignoring check");
        }

        if (disableAuthentication) {
            LOGGER.warn(
                    "Authentication for the pubsub push endpoint is disabled, this is not recommended for production environments");
            return true;
        }

        if (Strings.isNullOrEmpty(authorizationHeader)) {
            LOGGER.error("No authentication header found, denying the pubsub message");
            return false;
        }

        if (!authorizationHeader.startsWith("Bearer")) {
            LOGGER.error("Authentication header does not have required prefix, denying the pubsub message");
            return false;
        }

        var token = authorizationHeader.substring("Bearer".length()).trim();

        try {
            var idToken = verifier.verify(token);
            if (idToken == null) {
                LOGGER.error("No valid authentication header found, denying the pubsub message");
                return false;
            }

            if (!Boolean.TRUE.equals(idToken.getPayload().getEmailVerified())) {
                LOGGER.error("The email verified flag in the token payload was not set, denying the pubsub message.");
                return false;
            }

            if (!serviceAccountEmail.equals(idToken.getPayload().getEmail())) {
                LOGGER.error("Incorrect service account email detected, denying the pubsub message.");
                return false;
            }

            return true;
        } catch (Exception e) {
            LOGGER.error("Unkown error handling a pubsub push request, denying the pubsub message", e);
            return false;
        }
    }
}
