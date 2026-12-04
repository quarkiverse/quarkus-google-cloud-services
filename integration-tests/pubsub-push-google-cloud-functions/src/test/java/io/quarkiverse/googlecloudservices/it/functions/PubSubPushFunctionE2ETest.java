package io.quarkiverse.googlecloudservices.it.functions;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import com.google.protobuf.ByteString;
import com.google.pubsub.v1.PubsubMessage;

import io.quarkiverse.googlecloudservices.pubsub.QuarkusPubSub;
import io.quarkus.google.cloud.functions.test.FunctionType;
import io.quarkus.google.cloud.functions.test.WithFunction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * The emulator pushes a published message to the function, using the automatically detected port.
 */
@QuarkusTest
@WithFunction(FunctionType.HTTP)
@TestProfile(PubSubPushFunctionE2ETest.Profile.class)
public class PubSubPushFunctionE2ETest {

    @Inject
    QuarkusPubSub pubSub;

    public static final class Profile implements QuarkusTestProfile {

        @Override
        public String getConfigProfile() {
            return "push-e2e";
        }
    }

    @Test
    public void testPublishedMessageIsPushedToFunction() throws IOException, InterruptedException {
        pubSub.createTopicsAndPushSubscriptions(Map.of("fn-push-topic", List.of(PushFunction.SUBSCRIPTION)));
        var data = new byte[] { 'h', 'i', 0, (byte) 0xff, (byte) 0x80 };

        var publisher = pubSub.publisher("fn-push-topic");
        try {
            publisher.publish(PubsubMessage.newBuilder().setData(ByteString.copyFrom(data)).build());
        } finally {
            publisher.shutdown();
            publisher.awaitTermination(10, TimeUnit.SECONDS);
        }

        await().atMost(10, TimeUnit.SECONDS)
                .untilAsserted(() -> given()
                        .when().get("/")
                        .then()
                        .statusCode(200)
                        .body(equalTo(Base64.getEncoder().encodeToString(data))));
    }
}
