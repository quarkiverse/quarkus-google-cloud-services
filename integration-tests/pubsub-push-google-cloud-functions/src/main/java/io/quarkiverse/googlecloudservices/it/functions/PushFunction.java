package io.quarkiverse.googlecloudservices.it.functions;

import java.io.IOException;
import java.util.Base64;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import com.google.cloud.functions.HttpFunction;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

import io.quarkiverse.googlecloudservices.pubsub.QuarkusPubSub;
import io.quarkiverse.googlecloudservices.pubsub.push.PubSubPushFunctionHandler;
import io.quarkus.runtime.StartupEvent;

/**
 * Function receiving pubsub push messages. A GET returns the data of the last received message, base64 encoded.
 */
@ApplicationScoped
public class PushFunction implements HttpFunction {

    public static final String SUBSCRIPTION = "fn-push-subscription";

    @Inject
    PubSubPushFunctionHandler handler;

    @Inject
    QuarkusPubSub pubSub;

    private volatile String lastMessage = "";

    void init(@Observes StartupEvent event) throws IOException {
        pubSub.subscriber(SUBSCRIPTION, (message, consumer) -> {
            lastMessage = Base64.getEncoder().encodeToString(message.getData().toByteArray());
            consumer.ack();
        }).startAsync().awaitRunning();
    }

    @Override
    public void service(HttpRequest request, HttpResponse response) throws Exception {
        if ("GET".equals(request.getMethod())) {
            response.getWriter().write(lastMessage);
            return;
        }
        handler.handle(request, response);
    }
}
