package com.commercialbanking.user.infrastructure.delivery;

import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MailpitInvitationDeliveryTest {

    private static final Instant NOW =
            Instant.parse("2026-12-09T10:00:00Z");

    private static final Instant EXPIRES_AT =
            NOW.plus(Duration.ofHours(24));

    private static final String EMAIL =
            "member@example.test";

    // Synthetic credential for automated testing only.
    private static final String TOKEN =
            "A".repeat(43);

    private final UUID companyId = UUID.randomUUID();

    private final UUID memberId = UUID.randomUUID();

    private final UUID invitationId = UUID.randomUUID();

    @Mock
    private HttpClient httpClient;

    @Mock
    private HttpResponse<Void> response;

    private JsonMapper jsonMapper;

    private MailpitInvitationDelivery delivery;

    @BeforeEach
    void setUp() {

        jsonMapper = JsonMapper.builder().build();

        delivery = new MailpitInvitationDelivery(
                httpClient,
                jsonMapper,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void confirmedMailpitAcceptanceReturnsAccepted() {

        stubResponse(200);

        assertEquals(
                InvitationDeliveryOutcome.ACCEPTED,
                deliver(EMAIL, TOKEN, EXPIRES_AT)
        );

        ArgumentCaptor<HttpRequest> captor =
                ArgumentCaptor.forClass(HttpRequest.class);

        verify(httpClient).sendAsync(
                captor.capture(),
                any(HttpResponse.BodyHandler.class)
        );

        HttpRequest request = captor.getValue();

        // The invitation may only be submitted to
        // the fixed local Mailpit endpoint.
        assertEquals(
                URI.create(
                        "http://127.0.0.1:8025/api/v1/send"
                ),
                request.uri()
        );

        assertEquals("POST", request.method());

        assertEquals(
                Duration.ofSeconds(5),
                request.timeout().orElseThrow()
        );

        assertEquals(
                "application/json",
                request.headers()
                        .firstValue("Content-Type")
                        .orElseThrow()
        );

        verifyNoMoreInteractions(httpClient);
    }

    @Test
    void unexpectedHttpResponseRemainsUncertain() {

        stubResponse(503);

        assertEquals(
                InvitationDeliveryOutcome.UNKNOWN,
                deliver(EMAIL, TOKEN, EXPIRES_AT)
        );

        // Do not automatically submit another invitation.
        verify(httpClient, times(1)).sendAsync(
                any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)
        );
    }

    @Test
    void networkTimeoutDoesNotReportConfirmedFailure() {

        CompletableFuture<HttpResponse<Void>> failedRequest =
                CompletableFuture.failedFuture(
                        new HttpTimeoutException(
                                "Synthetic provider timeout"
                        )
                );

        when(httpClient.sendAsync(
                any(HttpRequest.class),
                org.mockito.ArgumentMatchers
                        .<HttpResponse.BodyHandler<Void>>any()
        )).thenReturn(failedRequest);

        assertEquals(
                InvitationDeliveryOutcome.UNKNOWN,
                deliver(EMAIL, TOKEN, EXPIRES_AT)
        );

        verify(httpClient, times(1)).sendAsync(
                any(HttpRequest.class),
                any(HttpResponse.BodyHandler.class)
        );
    }

    @Test
    void realRecipientAddressIsRejected() {

        assertEquals(
                InvitationDeliveryOutcome.REJECTED,

                deliver(
                        "employee@example.com",
                        TOKEN,
                        EXPIRES_AT
                )
        );

        // Real employee addresses must never reach
        // this development-only delivery provider.
        verifyNoInteractions(httpClient);
    }

    @Test
    void recipientHeaderInjectionIsRejected() {

        String invalidEmail =
                "member@example.test\r\n"
                        + "Bcc: other@example.test";

        assertEquals(
                InvitationDeliveryOutcome.REJECTED,
                deliver(invalidEmail, TOKEN, EXPIRES_AT)
        );

        verifyNoInteractions(httpClient);
    }

    @Test
    void malformedCredentialIsRejected() {

        assertEquals(
                InvitationDeliveryOutcome.REJECTED,

                deliver(
                        EMAIL,
                        "invalid-token",
                        EXPIRES_AT
                )
        );

        verifyNoInteractions(httpClient);
    }

    @Test
    void expiredInvitationIsNotSubmitted() {

        // At the exact expiration boundary the
        // invitation must no longer be delivered.
        assertEquals(
                InvitationDeliveryOutcome.REJECTED,
                deliver(EMAIL, TOKEN, NOW)
        );

        verifyNoInteractions(httpClient);
    }

    @Test
    void missingRecipientIsRejected() {

        assertEquals(
                InvitationDeliveryOutcome.REJECTED,
                deliver(null, TOKEN, EXPIRES_AT)
        );

        verifyNoInteractions(httpClient);
    }

    @Test
    void payloadContainsExpectedInvitationInformation() {

        String payload = delivery.buildPayload(
                EMAIL,
                invitationId,
                TOKEN,
                EXPIRES_AT
        );

        var root = jsonMapper.readTree(payload);

        assertEquals(
                "enrollment@example.test",

                root.path("From")
                        .path("Email")
                        .asText()
        );

        assertEquals(
                EMAIL,

                root.path("To")
                        .get(0)
                        .path("Email")
                        .asText()
        );

        String subject =
                root.path("Subject").asText();

        String message =
                root.path("Text").asText();

        assertTrue(
                subject.contains(invitationId.toString())
        );

        // Never include the credential in the subject.
        assertFalse(subject.contains(TOKEN));

        assertTrue(message.contains(TOKEN));

        assertTrue(
                message.contains(EXPIRES_AT.toString())
        );

        assertTrue(
                message.contains("DEVELOPMENT TEST ONLY")
        );

        assertEquals(
                1,
                root.path("To").size()
        );
    }

    // ---------- Shared test helpers ----------

    private InvitationDeliveryOutcome deliver(
            String recipient,
            String token,
            Instant expiresAt) {

        return delivery.deliver(
                companyId,
                memberId,
                invitationId,
                recipient,
                token,
                expiresAt
        );
    }

    private void stubResponse(int statusCode) {

        when(response.statusCode())
                .thenReturn(statusCode);

        when(httpClient.sendAsync(
                any(HttpRequest.class),
                org.mockito.ArgumentMatchers
                        .<HttpResponse.BodyHandler<Void>>any()
        )).thenReturn(
                CompletableFuture.completedFuture(response)
        );
    }
}