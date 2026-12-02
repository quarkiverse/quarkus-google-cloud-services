package io.quarkiverse.googlecloudservices.it.functions;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import java.util.Set;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.json.webtoken.JsonWebSignature;

import io.quarkiverse.googlecloudservices.pubsub.push.TokenVerifier;
import io.quarkus.google.cloud.functions.test.FunctionType;
import io.quarkus.google.cloud.functions.test.WithFunction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;

/**
 * Verifies the request checks of the function. The token verifier is mocked, as real verification requires a token
 * signed by Google.
 */
@QuarkusTest
@WithFunction(FunctionType.HTTP)
@TestProfile(PubSubPushFunctionAuthTest.Profile.class)
public class PubSubPushFunctionAuthTest {

    @ConfigProperty(name = "quarkus.google.cloud.project-id")
    String projectId;

    public static final class Profile implements QuarkusTestProfile {

        @Override
        public Set<Class<?>> getEnabledAlternatives() {
            return Set.of(MockTokenVerifier.class);
        }
    }

    @Alternative
    @ApplicationScoped
    @Priority(1)
    public static final class MockTokenVerifier implements TokenVerifier {

        @Override
        public GoogleIdToken verify(String token) {
            var payload = new GoogleIdToken.Payload();
            payload.setEmailVerified(!"unverified".equals(token));
            payload.setEmail("wrong-email".equals(token) ? "other@google.com" : "testme@google.com");
            return new GoogleIdToken(new JsonWebSignature.Header(), payload, new byte[0], new byte[0]);
        }
    }

    private RequestSpecification push(String bearer, String body) {
        return given()
                .header("Authorization", "Bearer " + bearer)
                .contentType(ContentType.JSON)
                .body(body);
    }

    private String message() {
        return "{\"subscription\": \"projects/" + projectId + "/subscriptions/" + PushFunction.SUBSCRIPTION + "\","
                + "\"message\": {\"messageId\": \"1\", \"data\": \"aGVsbG8=\"}}";
    }

    @Test
    public void testAcceptedMessageReachesListener() {
        push("owner", message()).when().post("/?token=testtoken").then().statusCode(200);
        given().when().get("/").then().statusCode(200).body(equalTo("aGVsbG8="));
    }

    @Test
    public void testMissingVerificationToken() {
        push("owner", message()).when().post("/").then().statusCode(401);
    }

    @Test
    public void testWrongVerificationToken() {
        push("owner", message()).when().post("/?token=wrong").then().statusCode(401);
    }

    @Test
    public void testMissingAuthorizationHeader() {
        given().contentType(ContentType.JSON).body(message())
                .when().post("/?token=testtoken").then().statusCode(401);
    }

    @Test
    public void testUnverifiedEmail() {
        push("unverified", message()).when().post("/?token=testtoken").then().statusCode(401);
    }

    @Test
    public void testWrongEmail() {
        push("wrong-email", message()).when().post("/?token=testtoken").then().statusCode(401);
    }

    @Test
    public void testInvalidBody() {
        push("owner", "nonsense").when().post("/?token=testtoken").then().statusCode(400);
    }

    @Test
    public void testMethodNotAllowed() {
        given().when().put("/?token=testtoken").then().statusCode(405);
    }
}
