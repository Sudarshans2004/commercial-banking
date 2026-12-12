package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityCommand;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityResult;
import com.commercialbanking.bankingservice.application.ProductServiceCompatibilityService;

import com.commercialbanking.bankingservice.domain.policy.ProductServiceMutationPolicy.Decision;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePrecondition;
import com.commercialbanking.bankingservice.domain.policy.ProductServicePreconditionFailedException;

import com.commercialbanking.bankingservice.web.dto.ProductServiceCompatibilityRequest;

import com.commercialbanking.common.web.ApiErrorCode;
import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.common.web.ResourceVersionHeaders
        .MissingIfMatchException;

import org.junit.jupiter.api.Test;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies compatibility controller orchestration.
 *
 * These are direct controller unit tests.
 * Actual HTTP and security enforcement will be
 * verified separately using MockMvc.
 */
class ProductServiceCompatibilityControllerTest {

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID COMPATIBILITY_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String REASON =
            "Approved compatibility decision";

    private final ProductServiceCompatibilityService service =
            mock(ProductServiceCompatibilityService.class);

    private final ProductServiceCompatibilityController controller =
            new ProductServiceCompatibilityController(
                    service
            );

    private final JsonMapper mapper =
            JsonMapper.builder().build();

    /**
     * Creates a request using actual JSON
     * deserialization.
     */
    private ProductServiceCompatibilityRequest validRequest(
            boolean supported
    ) throws Exception {

        String body = """
                {
                    "supported": %s,
                    "reason": "%s"
                }
                """.formatted(
                supported,
                REASON
        );

        return mapper.readValue(

                body,

                ProductServiceCompatibilityRequest.class
        );
    }

    private String compatibilityLocation() {

        return "/api/v1/bank/account-types/"
                + PRODUCT_ID
                + "/services/"
                + SERVICE_ID;
    }

    /**
     * Successful creation must return 201,
     * Location, ETag and the shared response envelope.
     */
    @Test
    void shouldReturnCreatedCompatibility()
            throws Exception {

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_NONE_MATCH,

                "*"
        );

        when(service.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                new ProductServiceCompatibilityCommand(
                        true,
                        REASON
                ),

                ProductServicePrecondition.forCreation(),

                CORRELATION_ID

        )).thenReturn(

                new ProductServiceCompatibilityResult(

                        COMPATIBILITY_ID,

                        PRODUCT_ID,

                        SERVICE_ID,

                        true,

                        1L,

                        Decision.CREATE
                )
        );

        var response = controller.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                validRequest(true),

                CORRELATION_ID.toString(),

                servletRequest
        );

        assertEquals(

                HttpStatus.CREATED,

                response.getStatusCode()
        );

        assertEquals(

                "\"1\"",

                response.getHeaders().getETag()
        );

        assertNotNull(
                response.getHeaders().getLocation()
        );

        assertEquals(

                compatibilityLocation(),

                response.getHeaders()
                        .getLocation()
                        .toString()
        );

        assertEquals(

                "no-store",

                response.getHeaders().getCacheControl()
        );

        assertEquals(

                CORRELATION_ID.toString(),

                response.getHeaders().getFirst(
                        CorrelationIdFilter.HEADER_NAME
                )
        );

        assertNotNull(response.getBody());

        var json = mapper.readTree(

                mapper.writeValueAsString(
                        response.getBody()
                )
        );

        var data = json.get("data");

        assertEquals(

                COMPATIBILITY_ID.toString(),

                data.get("id").asText()
        );

        assertTrue(data.get("supported").asBoolean());

        assertEquals(

                1L,

                data.get("version").asLong()
        );

        assertFalse(data.has("decision"));

        assertEquals(

                CORRELATION_ID.toString(),

                json.get("meta")
                        .get("correlationId")
                        .asText()
        );
    }

    /**
     * Both changed and unchanged existing
     * compatibility decisions return 200.
     *
     * The response version must originate from
     * the persisted application result.
     */
    @ParameterizedTest
    @EnumSource(

            value = Decision.class,

            names = {"UPDATE", "UNCHANGED"}
    )
    void shouldReturnExistingCompatibility(
            Decision decision
    ) throws Exception {

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_MATCH,

                "\"1\""
        );

        long resultingVersion =
                decision == Decision.UPDATE
                        ? 2L
                        : 1L;

        when(service.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                new ProductServiceCompatibilityCommand(
                        false,
                        REASON
                ),

                ProductServicePrecondition.forUpdate(1L),

                CORRELATION_ID

        )).thenReturn(

                new ProductServiceCompatibilityResult(

                        COMPATIBILITY_ID,

                        PRODUCT_ID,

                        SERVICE_ID,

                        false,

                        resultingVersion,

                        decision
                )
        );

        var response = controller.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                validRequest(false),

                CORRELATION_ID.toString(),

                servletRequest
        );

        assertEquals(

                HttpStatus.OK,

                response.getStatusCode()
        );

        assertEquals(

                "\"" + resultingVersion + "\"",

                response.getHeaders().getETag()
        );

        assertNull(
                response.getHeaders().getLocation()
        );

        assertEquals(

                "no-store",

                response.getHeaders().getCacheControl()
        );

        assertNotNull(response.getBody());

        var data = mapper.readTree(

                mapper.writeValueAsString(
                        response.getBody()
                )

        ).get("data");

        assertFalse(
                data.get("supported").asBoolean()
        );

        assertEquals(

                resultingVersion,

                data.get("version").asLong()
        );
    }

    /**
     * Missing conditional headers must prevent
     * application-service execution.
     */
    @Test
    void shouldRejectMissingPreconditions()
            throws Exception {

        var request =
                validRequest(true);

        var servletRequest =
                new MockHttpServletRequest();

        assertThrowsExactly(

                MissingIfMatchException.class,

                () -> controller.changeCompatibility(

                        PRODUCT_ID,

                        SERVICE_ID,

                        request,

                        CORRELATION_ID.toString(),

                        servletRequest
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Conflicting conditional headers must fail
     * before accessing business resources.
     */
    @Test
    void shouldRejectConflictingPreconditions()
            throws Exception {

        var request =
                validRequest(true);

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_MATCH,

                "\"1\""
        );

        servletRequest.addHeader(

                HttpHeaders.IF_NONE_MATCH,

                "*"
        );

        var failure = assertThrowsExactly(

                BankServiceRequestException.class,

                () -> controller.changeCompatibility(

                        PRODUCT_ID,

                        SERVICE_ID,

                        request,

                        CORRELATION_ID.toString(),

                        servletRequest
                )
        );

        assertEquals(

                ApiErrorCode.REQUEST_MALFORMED,

                failure.getErrorCode()
        );

        verifyNoInteractions(service);
    }

    /**
     * Duplicate conditional headers must not be
     * silently reduced to the first supplied value.
     */
    @Test
    void shouldRejectDuplicateCreateOnlyHeaders()
            throws Exception {

        var request =
                validRequest(true);

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_NONE_MATCH,

                "*"
        );

        servletRequest.addHeader(

                HttpHeaders.IF_NONE_MATCH,

                "*"
        );

        assertThrowsExactly(

                BankServiceRequestException.class,

                () -> controller.changeCompatibility(

                        PRODUCT_ID,

                        SERVICE_ID,

                        request,

                        CORRELATION_ID.toString(),

                        servletRequest
                )
        );

        verifyNoInteractions(service);
    }

    /**
     * Missing supported must not accidentally
     * trigger compatibility withdrawal.
     */
    @Test
    void shouldRejectMissingSupportedField()
            throws Exception {

        var request = mapper.readValue(

                """
                {
                    "reason": "Approved compatibility decision"
                }
                """,

                ProductServiceCompatibilityRequest.class
        );

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_MATCH,

                "\"1\""
        );

        var failure = assertThrowsExactly(

                BankServiceRequestException.class,

                () -> controller.changeCompatibility(

                        PRODUCT_ID,

                        SERVICE_ID,

                        request,

                        CORRELATION_ID.toString(),

                        servletRequest
                )
        );

        assertEquals(

                ApiErrorCode.VALIDATION_FAILED,

                failure.getErrorCode()
        );

        verifyNoInteractions(service);
    }

    /**
     * Stale persisted versions are classified by
     * the application service.
     *
     * The controller must propagate the dedicated
     * precondition failure for HTTP exception mapping.
     */
    @Test
    void shouldPropagateStaleVersionFailure()
            throws Exception {

        var request =
                validRequest(false);

        var servletRequest =
                new MockHttpServletRequest();

        servletRequest.addHeader(

                HttpHeaders.IF_MATCH,

                "\"1\""
        );

        var failure =
                new ProductServicePreconditionFailedException();

        when(service.changeCompatibility(

                PRODUCT_ID,

                SERVICE_ID,

                new ProductServiceCompatibilityCommand(
                        false,
                        REASON
                ),

                ProductServicePrecondition.forUpdate(1L),

                CORRELATION_ID

        )).thenThrow(failure);

        var actual = assertThrowsExactly(

                ProductServicePreconditionFailedException.class,

                () -> controller.changeCompatibility(

                        PRODUCT_ID,

                        SERVICE_ID,

                        request,

                        CORRELATION_ID.toString(),

                        servletRequest
                )
        );

        assertSame(failure, actual);
    }
}