package io.quarkiverse.googlecloudservices.pubsub.push;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

import tools.jackson.databind.json.JsonMapper;

class PubSubPushFunctionHandlerTest {

    private static final String BODY = "{\"subscription\":\"projects/p/subscriptions/s\","
            + "\"message\":{\"messageId\":\"1\",\"data\":\"aGk=\"}}";

    private final PubSubPushFunctionHandler handler = new PubSubPushFunctionHandler();
    private final HttpRequest request = mock(HttpRequest.class);
    private final HttpResponse response = mock(HttpResponse.class);

    @BeforeEach
    void setup() {
        handler.dispatcher = mock(MessageDispatcher.class);
        handler.tokenVerifier = mock(TokenVerifier.class);
        handler.jsonMapper = JsonMapper.builder().build();
        handler.verificationToken = Optional.of("secret");
        handler.serviceAccountEmail = Optional.empty();
        handler.disableAuthentication = true;
        handler.ackTimeoutSeconds = 1;
        when(request.getMethod()).thenReturn("POST");
        when(request.getQueryParameters()).thenReturn(Map.of("token", List.of("secret")));
        when(request.getFirstHeader("Authorization")).thenReturn(Optional.empty());
    }

    private void body(String body) throws Exception {
        when(request.getInputStream()).thenReturn(new ByteArrayInputStream(body.getBytes()));
    }

    private void respond(boolean ack) {
        doAnswer(invocation -> {
            MessageDispatcher.Response r = invocation.getArgument(1);
            if (ack) {
                r.ack();
            } else {
                r.nack();
            }
            return null;
        }).when(handler.dispatcher).dispatchMessageToListener(any(), any());
    }

    @Test
    void binaryDataIsPreserved() throws Exception {
        var data = new byte[] { 0, (byte) 0xff, (byte) 0xfe, 10, (byte) 0x80 };
        body(BODY.replace("aGk=", Base64.getEncoder().encodeToString(data)));
        var received = new AtomicReference<byte[]>();
        doAnswer(invocation -> {
            PubSubMessageJson message = invocation.getArgument(0);
            received.set(message.toPubsub().getData().toByteArray());
            MessageDispatcher.Response r = invocation.getArgument(1);
            r.ack();
            return null;
        }).when(handler.dispatcher).dispatchMessageToListener(any(), any());
        handler.handle(request, response);
        assertArrayEquals(data, received.get());
    }

    @Test
    void ackGives200() throws Exception {
        body(BODY);
        respond(true);
        handler.handle(request, response);
        verify(response).setStatusCode(200);
    }

    @Test
    void nackGives500() throws Exception {
        body(BODY);
        respond(false);
        handler.handle(request, response);
        verify(response).setStatusCode(500);
    }

    @Test
    void missingAckTimesOut() throws Exception {
        body(BODY);
        handler.handle(request, response);
        verify(response).setStatusCode(500);
    }

    @Test
    void wrongTokenGives401() throws Exception {
        when(request.getQueryParameters()).thenReturn(Map.of("token", List.of("wrong")));
        handler.handle(request, response);
        verify(response).setStatusCode(401);
        verifyNoInteractions(handler.dispatcher);
    }

    @Test
    void missingAuthorizationGives401() throws Exception {
        handler.disableAuthentication = false;
        handler.serviceAccountEmail = Optional.of("a@example.com");
        handler.handle(request, response);
        verify(response).setStatusCode(401);
        verifyNoInteractions(handler.dispatcher);
    }

    @Test
    void invalidBodyGives400() throws Exception {
        body("nonsense");
        handler.handle(request, response);
        verify(response).setStatusCode(400);
        verifyNoInteractions(handler.dispatcher);
    }
}
