package com.commercialbanking.user.infrastructure.delivery;

import com.commercialbanking.user.application.port.InvitationDelivery;
import com.commercialbanking.user.domain.InvitationDeliveryOutcome;

import jakarta.annotation.PreDestroy;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Development-only adapter that captures invitation emails
 * in a local Mailpit instance.
 *
 * This adapter must never deliver production invitations
 * or be treated as proof of recipient email ownership.
 */
@Component
@Profile("dev & !test & !integration & !prod & !production")
@ConditionalOnProperty(
        name = "app.company.invitation.mailpit.enabled",
        havingValue = "true"
)
public class MailpitInvitationDelivery
        implements InvitationDelivery {

    // Restrict development delivery to a local Mailpit server.
    // A configurable external destination is deliberately
    // not supported by this development adapter.
    private static final URI SEND_ENDPOINT =
            URI.create("http://127.0.0.1:8025/api/v1/send");

    private static final String SENDER =
            "enrollment@example.test";

    private static final Duration CONNECT_TIMEOUT =
            Duration.ofSeconds(2);

    private static final Duration REQUEST_TIMEOUT =
            Duration.ofSeconds(5);

    // Restrict delivery to simple synthetic test addresses.
    // Real employee email addresses must not be accepted.
    private static final Pattern TEST_EMAIL_PATTERN =
            Pattern.compile(
                    "[A-Za-z0-9_+\\-]+"
                            + "(?:\\.[A-Za-z0-9_+\\-]+)*"
                            + "@example\\.test"
            );

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("[A-Za-z0-9_-]{43}");

    private final HttpClient httpClient;

    private final JsonMapper jsonMapper;

    private final Clock clock;

    /**
     * Production construction of the development-only bean.
     *
     * Do not follow redirects or route credentials
     * through a configured external HTTP proxy.
     */
    public MailpitInvitationDelivery() {

        this(
                HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .followRedirects(
                                HttpClient.Redirect.NEVER
                        )
                        .proxy(ProxySelector.of(null))
                        .version(HttpClient.Version.HTTP_1_1)
                        .build(),

                JsonMapper.builder().build(),

                Clock.systemUTC()
        );
    }

    /**
     * Package-private constructor for isolated unit tests.
     *
     * Tests supply a mocked HTTP client and deterministic
     * server time without starting Mailpit.
     */
    MailpitInvitationDelivery(
            HttpClient httpClient,
            JsonMapper jsonMapper,
            Clock clock) {

        this.httpClient = httpClient;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    /**
     * Attempts to capture a synthetic invitation email.
     *
     * This operation must be invoked through the existing
     * post-commit invitation dispatcher.
     */
    @Override
    public InvitationDeliveryOutcome deliver(
            UUID companyId,
            UUID memberId,
            UUID invitationId,
            String storedEmail,
            String rawToken,
            Instant expiresAt) {

        // STEP 1:
        // Validate all required identifiers, recipient,
        // credential format and expiration before submission.
        //
        // A rejection here is definitive because no
        // external provider request has been made.
        if (companyId == null
                || memberId == null
                || invitationId == null
                || !allowedRecipient(storedEmail)
                || rawToken == null
                || !TOKEN_PATTERN.matcher(rawToken).matches()
                || expiresAt == null
                || !clock.instant().isBefore(expiresAt)) {

            return InvitationDeliveryOutcome.REJECTED;
        }

        // STEP 2:
        // Construct the provider-specific JSON payload.
        //
        // The credential belongs in the test email body,
        // never in a URL, request header or application log.
        String payload = buildPayload(
                storedEmail,
                invitationId,
                rawToken,
                expiresAt
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(SEND_ENDPOINT)
                .timeout(REQUEST_TIMEOUT)
                .header(
                        "Content-Type",
                        "application/json"
                )
                .POST(
                        HttpRequest.BodyPublishers
                                .ofString(payload)
                )
                .build();

        // STEP 3:
        // Submit exactly one application-level delivery request.
        //
        // The additional bounded wait prevents an
        // indefinitely blocked delivery operation.
        CompletableFuture<HttpResponse<Void>> submission =
                httpClient.sendAsync(
                        request,
                        HttpResponse.BodyHandlers.discarding()
                );

        try {

            HttpResponse<Void> response =
                    submission.get(
                            REQUEST_TIMEOUT.toMillis(),
                            TimeUnit.MILLISECONDS
                    );

            // Mailpit confirms successful message acceptance
            // using HTTP 200.
            if (response.statusCode() == 200) {

                return InvitationDeliveryOutcome.ACCEPTED;
            }

            // Conservatively preserve uncertainty for other
            // responses rather than incorrectly claiming that
            // the provider definitely did not store a message.
            return InvitationDeliveryOutcome.UNKNOWN;

        } catch (TimeoutException exception) {

            // Cancellation cannot establish whether the
            // provider already accepted the message.
            submission.cancel(true);

            return InvitationDeliveryOutcome.UNKNOWN;

        } catch (ExecutionException exception) {

            // Network and provider failures do not necessarily
            // prove that delivery was unsuccessful.
            return InvitationDeliveryOutcome.UNKNOWN;

        } catch (InterruptedException exception) {

            submission.cancel(true);

            // Preserve the interruption signal for the
            // calling thread.
            Thread.currentThread().interrupt();

            return InvitationDeliveryOutcome.UNKNOWN;
        }
    }

    /**
     * Allows only synthetic addresses for local testing.
     *
     * This is a development safety restriction, not
     * verification of email ownership.
     */
    private static boolean allowedRecipient(String email) {

        if (email == null
                || !TEST_EMAIL_PATTERN.matcher(email).matches()) {

            return false;
        }

        // Enforce the ordinary maximum local-part length
        // for the restricted test address format.
        return email.indexOf('@') <= 64;
    }

    /**
     * Builds the Mailpit-specific request body.
     *
     * Package-private visibility allows isolated tests
     * to verify the generated message structure.
     */
    String buildPayload(
            String recipient,
            UUID invitationId,
            String rawToken,
            Instant expiresAt) {

        String message = """
                DEVELOPMENT TEST ONLY

                A company administrator has issued an
                enrollment invitation for a synthetic member.

                Invitation reference: %s

                Enrollment credential: %s

                Expires at (UTC): %s

                This invitation does not activate your membership.

                Invitation redemption and identity enrollment
                will be implemented in D2.5.

                Do not forward this test message.
                """.formatted(
                invitationId,
                rawToken,
                expiresAt
        );

        // Jackson handles JSON escaping instead of relying
        // on manual JSON string concatenation.
        return jsonMapper.writeValueAsString(
                Map.of(
                        "From", Map.of(
                                "Name", "Banking Enrollment",
                                "Email", SENDER
                        ),

                        "To", List.of(
                                Map.of(
                                        "Email", recipient
                                )
                        ),

                        "Subject",
                        "Development enrollment invitation "
                                + invitationId,

                        "Text", message
                )
        );
    }

    /**
     * Release HTTP client resources when Spring shuts down.
     */
    @PreDestroy
    void shutdown() {

        httpClient.shutdownNow();
    }
}