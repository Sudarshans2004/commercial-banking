package com.commercialbanking.account.web;

import com.commercialbanking.account.application.AccountTypeApplicationService;
import com.commercialbanking.account.application.AccountTypeCreationService;
import com.commercialbanking.account.application.AccountTypeMaintenanceService;

import com.commercialbanking.account.domain.AccountTypeFamily;
import com.commercialbanking.account.domain.AccountTypeStatus;

import com.commercialbanking.account.web.dto.AccountTypeCreateRequest;
import com.commercialbanking.account.web.dto.AccountTypeListResponse;
import com.commercialbanking.account.web.dto.AccountTypeResponse;
import com.commercialbanking.account.web.dto.AccountTypeUpdateRequest;

import com.commercialbanking.common.web.CorrelationIdFilter;

import com.commercialbanking.security.FoundationSecurity;
import com.commercialbanking.security.SessionStatusVerifier;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.springframework.security.test.web.servlet.request
        .SecurityMockMvcRequestPostProcessors.jwt;

import static org.springframework.test.web.servlet.request
        .MockMvcRequestBuilders.*;

import static org.springframework.test.web.servlet.result
        .MockMvcResultMatchers.*;

/**
 * Verifies successful HTTP operations for the
 * Account Product Catalog.
 *
 * Related requirements:
 * FR-002, FR-036, FR-037, FR-038 and FR-041.
 *
 * The real MVC controller, DTO validation, correlation
 * filter and security configuration are exercised.
 *
 * Application services are mocked because persistence
 * and business transactions are tested separately.
 */
@WebMvcTest(AccountTypeController.class)
@Import({
        FoundationSecurity.class,
        AccountTypeErrors.class,
        CorrelationIdFilter.class
})
@TestPropertySource(properties = {
        "app.identity.bank-staff.issuer-uri=https://keycloak/realms/bank-staff",
        "app.identity.company.issuer-uri=https://keycloak/realms/company",
        "app.identity.audience=commercial-banking-api",

        // Isolate MVC and route authorization tests from live
        // identity event integration and Redis-backed sessions.
        // Session enforcement is verified in dedicated security tests.
        "app.identity.events.enabled=false"
})
class AccountTypeControllerTest {

    private static final String BASE_PATH =
            "/api/v1/bank/account-types";

    private static final UUID PRODUCT_ID =
            UUID.fromString(
                    "50000000-0000-0000-0000-000000000001"
            );

    private static final String PRODUCT_PATH =
            BASE_PATH + "/" + PRODUCT_ID;

    private static final String CORRELATION_ID =
            "c05a6a63-8b4f-4ce4-a1d6-39b94a9b0101";

    private static final UUID CORRELATION_UUID =
            UUID.fromString(CORRELATION_ID);

    private static final String BANK_ISSUER =
            "https://keycloak/realms/bank-staff";

    private static final Instant CREATED_AT =
            Instant.parse("2026-12-05T10:00:00Z");

    private static final Instant UPDATED_AT =
            Instant.parse("2026-12-05T11:00:00Z");

    private static final String VALID_CREATE_BODY = """
            {
                "productCode": "COMM_DDA",
                "family": "DDA",
                "displayName": "Commercial Checking",
                "interestBearing": false,
                "reason": "Introduce checking product"
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountTypeApplicationService applicationService;

    @MockitoBean
    private AccountTypeCreationService creationService;

    @MockitoBean
    private AccountTypeMaintenanceService maintenanceService;

    // Required by the actual security configuration.
    // Synthetic authenticated JWTs avoid external IdP calls.
    @MockitoBean
    private SessionStatusVerifier sessionStatusVerifier;

    /**
     * Verifies default listing and the standard
     * paginated response envelope.
     */
    @Test
    void listsAccountProductsSuccessfully() throws Exception {

        AccountTypeResponse product = product(
                "Commercial Checking",
                AccountTypeStatus.ACTIVE,
                1L
        );

        when(applicationService.listAccountTypes(
                isNull(),
                isNull(),
                isNull()
        )).thenReturn(
                listResult(
                        List.of(product),
                        null,
                        25
                )
        );

        var result = mockMvc.perform(

                get(BASE_PATH)

                        .with(bankStaff())

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )
        );

        assertSuccess(result, 200, CORRELATION_ID)

                .andExpect(jsonPath("$.data").isArray())

                .andExpect(jsonPath("$.data.length()").value(1))

                .andExpect(jsonPath("$.data[0].id")
                        .value(PRODUCT_ID.toString()))

                .andExpect(jsonPath("$.data[0].productCode")
                        .value("COMM_DDA"))

                .andExpect(jsonPath("$.data[0].family")
                        .value("DDA"))

                .andExpect(jsonPath("$.data[0].displayName")
                        .value("Commercial Checking"))

                .andExpect(jsonPath("$.data[0].interestBearing")
                        .value(false))

                .andExpect(jsonPath("$.data[0].status")
                        .value("ACTIVE"))

                .andExpect(jsonPath("$.data[0].version")
                        .value(1))

                .andExpect(jsonPath("$.page.pageSize")
                        .value(25))

                .andExpect(jsonPath("$.page.nextCursor")
                        .hasJsonPath())

                .andExpect(jsonPath("$.page.nextCursor")
                        .value(org.hamcrest.Matchers.nullValue()))

                // The public DTO must not expose internal
                // bank ownership or persistence fields.
                .andExpect(jsonPath("$.data[0].bankId")
                        .doesNotExist())

                .andExpect(jsonPath("$.data[0].createdBy")
                        .doesNotExist());

        // Pagination defaults remain the service's
        // responsibility rather than the controller's.
        verify(applicationService).listAccountTypes(
                null,
                null,
                null
        );

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    /**
     * Verifies that query filters and opaque continuation
     * cursors are passed unchanged to the listing service.
     */
    @Test
    void listsFilteredProductsWithPagination()
            throws Exception {

        String incomingCursor = "incoming-cursor";

        String nextCursor = "next-page-cursor";

        AccountTypeResponse product = product(
                "Commercial Checking",
                AccountTypeStatus.ACTIVE,
                1L
        );

        when(applicationService.listAccountTypes(
                eq(AccountTypeStatus.ACTIVE),
                eq(10),
                eq(incomingCursor)
        )).thenReturn(
                listResult(
                        List.of(product),
                        nextCursor,
                        10
                )
        );

        var result = mockMvc.perform(

                get(BASE_PATH)

                        .with(bankStaff())

                        .param("status", "ACTIVE")

                        .param("pageSize", "10")

                        .param("cursor", incomingCursor)

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )
        );

        assertSuccess(result, 200, CORRELATION_ID)

                .andExpect(jsonPath("$.data.length()")
                        .value(1))

                .andExpect(jsonPath("$.page.pageSize")
                        .value(10))

                .andExpect(jsonPath("$.page.nextCursor")
                        .value(nextCursor));

        // The controller must not decode, modify or
        // independently generate continuation cursors.
        verify(applicationService).listAccountTypes(
                AccountTypeStatus.ACTIVE,
                10,
                incomingCursor
        );
    }

    /**
     * An authorized bank with no matching account products
     * must receive an empty list, not HTTP 404.
     */
    @Test
    void returnsEmptyProductList() throws Exception {

        when(applicationService.listAccountTypes(
                isNull(),
                isNull(),
                isNull()
        )).thenReturn(
                listResult(
                        List.of(),
                        null,
                        25
                )
        );

        var result = mockMvc.perform(

                get(BASE_PATH)

                        .with(bankStaff())

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )
        );

        assertSuccess(result, 200, CORRELATION_ID)

                .andExpect(jsonPath("$.data").isArray())

                .andExpect(jsonPath("$.data.length()")
                        .value(0))

                .andExpect(jsonPath("$.page.pageSize")
                        .value(25))

                .andExpect(jsonPath("$.page.nextCursor")
                        .hasJsonPath())

                .andExpect(jsonPath("$.page.nextCursor")
                        .value(org.hamcrest.Matchers.nullValue()));
    }

    /**
     * Verifies POST request binding, command-key propagation,
     * correlation ID and the persisted resource version.
     */
    @Test
    void createsAccountProductSuccessfully()
            throws Exception {

        AccountTypeResponse product = product(
                "Commercial Checking",
                AccountTypeStatus.ACTIVE,
                1L
        );

        when(creationService.createAccountType(
                any(AccountTypeCreateRequest.class),
                eq("product-create-001"),
                eq(CORRELATION_UUID)
        )).thenReturn(product);

        var result = mockMvc.perform(

                post(BASE_PATH)

                        .with(bankStaff())

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )

                        .header(
                                "Idempotency-Key",
                                "product-create-001"
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content(VALID_CREATE_BODY)
        );

        assertSuccess(result, 201, CORRELATION_ID)

                .andExpect(header().string(
                        HttpHeaders.ETAG,
                        "\"1\""
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(PRODUCT_ID.toString()))

                .andExpect(jsonPath("$.data.productCode")
                        .value("COMM_DDA"))

                .andExpect(jsonPath("$.data.status")
                        .value("ACTIVE"))

                .andExpect(jsonPath("$.data.version")
                        .value(1))

                // Single-resource responses do not
                // contain pagination metadata.
                .andExpect(jsonPath("$.page")
                        .doesNotExist());

        // Capture the real DTO constructed by Jackson
        // and verify that all request fields are preserved.
        var captor =
                org.mockito.ArgumentCaptor.forClass(
                        AccountTypeCreateRequest.class
                );

        verify(creationService).createAccountType(
                captor.capture(),
                eq("product-create-001"),
                eq(CORRELATION_UUID)
        );

        AccountTypeCreateRequest request =
                captor.getValue();

        assertEquals(
                "COMM_DDA",
                request.productCode()
        );

        assertEquals(
                AccountTypeFamily.DDA,
                request.family()
        );

        assertEquals(
                "Commercial Checking",
                request.displayName()
        );

        assertEquals(
                Boolean.FALSE,
                request.interestBearing()
        );

        assertEquals(
                "Introduce checking product",
                request.reason()
        );

        verifyNoInteractions(
                applicationService,
                maintenanceService
        );
    }

    /**
     * Renaming a product must return the updated
     * display name and new resource version.
     *
     * The controller must forward the original If-Match
     * version to the maintenance service.
     */
    @Test
    void renamesAccountProductSuccessfully()
            throws Exception {

        AccountTypeResponse updatedProduct = product(
                "Business Commercial Checking",
                AccountTypeStatus.ACTIVE,
                2L
        );

        when(maintenanceService.maintainAccountType(
                eq(PRODUCT_ID),
                any(AccountTypeUpdateRequest.class),
                eq(1L),
                eq(CORRELATION_UUID)
        )).thenReturn(updatedProduct);

        String body = """
                {
                    "displayName": "Business Commercial Checking",
                    "reason": "Rename account product"
                }
                """;

        var result = mockMvc.perform(

                patch(PRODUCT_PATH)

                        .with(bankStaff())

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content(body)
        );

        assertSuccess(result, 200, CORRELATION_ID)

                .andExpect(header().string(
                        HttpHeaders.ETAG,
                        "\"2\""
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(PRODUCT_ID.toString()))

                .andExpect(jsonPath("$.data.productCode")
                        .value("COMM_DDA"))

                .andExpect(jsonPath("$.data.family")
                        .value("DDA"))

                .andExpect(jsonPath("$.data.displayName")
                        .value("Business Commercial Checking"))

                .andExpect(jsonPath("$.data.status")
                        .value("ACTIVE"))

                .andExpect(jsonPath("$.data.version")
                        .value(2))

                .andExpect(jsonPath("$.page")
                        .doesNotExist());

        var captor =
                org.mockito.ArgumentCaptor.forClass(
                        AccountTypeUpdateRequest.class
                );

        verify(maintenanceService).maintainAccountType(
                eq(PRODUCT_ID),
                captor.capture(),
                eq(1L),
                eq(CORRELATION_UUID)
        );

        AccountTypeUpdateRequest request =
                captor.getValue();

        assertEquals(
                "Business Commercial Checking",
                request.displayName()
        );

        // A rename request must not implicitly
        // request a product lifecycle transition.
        assertNull(request.status());

        assertEquals(
                "Rename account product",
                request.reason()
        );
    }

    /**
     * Verifies the public API contract for product
     * retirement without deleting the product.
     */
    @Test
    void retiresAccountProductSuccessfully()
            throws Exception {

        AccountTypeResponse retiredProduct = product(
                "Commercial Checking",
                AccountTypeStatus.RETIRED,
                2L
        );

        when(maintenanceService.maintainAccountType(
                eq(PRODUCT_ID),
                any(AccountTypeUpdateRequest.class),
                eq(1L),
                eq(CORRELATION_UUID)
        )).thenReturn(retiredProduct);

        String body = """
                {
                    "status": "RETIRED",
                    "reason": "Product no longer offered"
                }
                """;

        var result = mockMvc.perform(

                patch(PRODUCT_PATH)

                        .with(bankStaff())

                        .header(
                                CorrelationIdFilter.HEADER_NAME,
                                CORRELATION_ID
                        )

                        .header(
                                HttpHeaders.IF_MATCH,
                                "\"1\""
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content(body)
        );

        assertSuccess(result, 200, CORRELATION_ID)

                .andExpect(header().string(
                        HttpHeaders.ETAG,
                        "\"2\""
                ))

                .andExpect(jsonPath("$.data.id")
                        .value(PRODUCT_ID.toString()))

                .andExpect(jsonPath("$.data.displayName")
                        .value("Commercial Checking"))

                .andExpect(jsonPath("$.data.status")
                        .value("RETIRED"))

                .andExpect(jsonPath("$.data.version")
                        .value(2));

        var captor =
                org.mockito.ArgumentCaptor.forClass(
                        AccountTypeUpdateRequest.class
                );

        verify(maintenanceService).maintainAccountType(
                eq(PRODUCT_ID),
                captor.capture(),
                eq(1L),
                eq(CORRELATION_UUID)
        );

        AccountTypeUpdateRequest request =
                captor.getValue();

        // Retirement must not implicitly rename
        // the existing account product.
        assertNull(request.displayName());

        assertEquals(
                AccountTypeStatus.RETIRED,
                request.status()
        );

        assertEquals(
                "Product no longer offered",
                request.reason()
        );
    }

    /**
     * If the client does not supply a correlation ID,
     * the filter must generate one.
     *
     * The same identifier must reach the mutation service,
     * response header and response metadata.
     */
    @Test
    void generatesAndPropagatesCorrelationId()
            throws Exception {

        AccountTypeResponse product = product(
                "Commercial Checking",
                AccountTypeStatus.ACTIVE,
                1L
        );

        when(creationService.createAccountType(
                any(AccountTypeCreateRequest.class),
                eq("create-generated-correlation"),
                any(UUID.class)
        )).thenReturn(product);

        var result = mockMvc.perform(

                post(BASE_PATH)

                        .with(bankStaff())

                        .header(
                                "Idempotency-Key",
                                "create-generated-correlation"
                        )

                        .contentType(MediaType.APPLICATION_JSON)

                        .content(VALID_CREATE_BODY)
        );

        String generatedId = result.andReturn()

                .getResponse()

                .getHeader(
                        CorrelationIdFilter.HEADER_NAME
                );

        assertNotNull(generatedId);

        UUID generatedUuid = assertDoesNotThrow(
                () -> UUID.fromString(generatedId)
        );

        assertSuccess(result, 201, generatedId);

        // The controller must reuse the generated UUID,
        // not generate a second ID for the audit command.
        verify(creationService).createAccountType(
                any(AccountTypeCreateRequest.class),
                eq("create-generated-correlation"),
                eq(generatedUuid)
        );
    }

    /**
     * Constructs a synthetic authenticated bank-staff
     * principal for controller-level security testing.
     */
    private RequestPostProcessor bankStaff() {

        return jwt().jwt(token -> token

                .issuer(BANK_ISSUER)

                .subject("test-bank-admin")
        );
    }

    /**
     * Creates a real product response DTO so Jackson
     * serializes the same structure used in production.
     */
    private AccountTypeResponse product(
            String displayName,
            AccountTypeStatus status,
            long version
    ) {

        return new AccountTypeResponse(

                PRODUCT_ID,

                "COMM_DDA",

                AccountTypeFamily.DDA,

                displayName,

                false,

                status,

                CREATED_AT,

                version == 1L
                        ? CREATED_AT
                        : UPDATED_AT,

                version
        );
    }

    /**
     * Constructs a real paginated service response.
     *
     * Use immutable DTOs instead of mocking data objects.
     * This exercises the actual pagination invariants and
     * avoids nested Mockito stubbing operations.
     */
    private AccountTypeListResponse listResult(
            List<AccountTypeResponse> products,
            String nextCursor,
            int pageSize
    ) {

        return new AccountTypeListResponse(

                products,

                new AccountTypeListResponse.PageMetadata(
                        nextCursor,
                        pageSize
                )
        );
    }
    /**
     * Common assertions for the successful API contract.
     */
    private ResultActions assertSuccess(
            ResultActions result,
            int expectedStatus,
            String correlationId
    ) throws Exception {

        return result

                .andExpect(status().is(expectedStatus))

                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON
                ))

                .andExpect(jsonPath("$.meta.correlationId")
                        .value(correlationId))

                .andExpect(header().string(
                        CorrelationIdFilter.HEADER_NAME,
                        correlationId
                ))

                .andExpect(header().string(
                        HttpHeaders.CACHE_CONTROL,
                        "no-store"
                ))

                .andExpect(jsonPath("$.error")
                        .doesNotExist());
    }
}