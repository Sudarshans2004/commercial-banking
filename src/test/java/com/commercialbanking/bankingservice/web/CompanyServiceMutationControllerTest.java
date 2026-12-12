package com.commercialbanking.bankingservice.web;

import com.commercialbanking.bankingservice.application.CompanyServiceCreationResult;
import com.commercialbanking.bankingservice.application.CompanyServiceCreationService;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceResult;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceService;
import com.commercialbanking.bankingservice.application.CompanyServiceNoChangeException;
import com.commercialbanking.bankingservice.application.CompanyServiceProvisioningCommand;
import com.commercialbanking.bankingservice.application.CompanyServiceMaintenanceCommand;

import com.commercialbanking.bankingservice.domain.CompanyServiceStatus;
import com.commercialbanking.bankingservice.domain.policy.CompanyServicePolicyException;

import com.commercialbanking.common.web.CorrelationIdFilter;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CompanyServiceMutationControllerTest {

    private static final UUID COMPANY_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID PROVISIONING_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String KEY =
            "company-service-creation-test-001";

    private static final String REASON =
            "Approved service provisioning";

    private static final String URL =
            "/api/v1/bank/companies/"
                    + COMPANY_ID
                    + "/services";

    private static final String ITEM_URL =
            URL + "/" + PROVISIONING_ID;

    private CompanyServiceCreationService creationService;

    private CompanyServiceMaintenanceService maintenanceService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {

        creationService =
                mock(CompanyServiceCreationService.class);

        maintenanceService =
                mock(CompanyServiceMaintenanceService.class);

        var controller =
                new CompanyServiceMutationController(
                        creationService,
                        maintenanceService,
                        JsonMapper.builder().build()
                );

        /*
         * Exercise actual MVC request conversion and
         * centralized controller exception handling.
         *
         * Full JWT and security-filter tests follow
         * separately in P6.7.7B.
         */
        mvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(
                        new CompanyServiceMutationErrors()
                )
                .build();
    }

    private String creationBody() {

        return """
                {
                    "serviceId": "%s",
                    "reason": "%s"
                }
                """.formatted(SERVICE_ID, REASON);
    }

    private String suspensionBody() {

        return """
                {
                    "status": "SUSPENDED",
                    "reason": "%s"
                }
                """.formatted(REASON);
    }

    /**
     * Verify the initial provisioning response,
     * Location, ETag and correlation envelope.
     */
    @Test
    void shouldCreateCompanyService() throws Exception {

        when(creationService.create(
                eq(COMPANY_ID),
                any(CompanyServiceProvisioningCommand.class),
                eq(KEY),
                eq(CORRELATION_ID)
        )).thenReturn(
                CompanyServiceCreationResult.created(
                        PROVISIONING_ID,
                        COMPANY_ID,
                        SERVICE_ID
                )
        );

        mvc.perform(
                        post(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(creationBody())
                )
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("Location", ITEM_URL))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id")
                        .value(PROVISIONING_ID.toString()))
                .andExpect(jsonPath("$.data.status").value("ENABLED"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.epoch").value(1))
                .andExpect(jsonPath("$.meta.correlationId")
                        .value(CORRELATION_ID.toString()));

        verify(creationService).create(
                COMPANY_ID,
                new CompanyServiceProvisioningCommand(
                        SERVICE_ID,
                        REASON
                ),
                KEY,
                CORRELATION_ID
        );

        verifyNoInteractions(maintenanceService);
    }

    /**
     * Verify exact association ID, expected version
     * and resulting persisted generations.
     */
    @Test
    void shouldSuspendCompanyService() throws Exception {

        when(maintenanceService.maintain(
                eq(COMPANY_ID),
                eq(PROVISIONING_ID),
                any(CompanyServiceMaintenanceCommand.class),
                eq(1L),
                eq(CORRELATION_ID)
        )).thenReturn(
                new CompanyServiceMaintenanceResult(
                        PROVISIONING_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        CompanyServiceStatus.SUSPENDED,
                        2L,
                        2L
                )
        );

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(suspensionBody())
                )
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.status")
                        .value("SUSPENDED"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.epoch").value(2));

        verify(maintenanceService).maintain(
                COMPANY_ID,
                PROVISIONING_ID,
                new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.SUSPENDED,
                        REASON
                ),
                1L,
                CORRELATION_ID
        );

        verifyNoInteractions(creationService);
    }

    /**
     * Verify restoration returns the next version
     * without resetting the advanced epoch.
     */
    @Test
    void shouldRestoreCompanyService() throws Exception {

        when(maintenanceService.maintain(
                eq(COMPANY_ID),
                eq(PROVISIONING_ID),
                any(CompanyServiceMaintenanceCommand.class),
                eq(2L),
                eq(CORRELATION_ID)
        )).thenReturn(
                new CompanyServiceMaintenanceResult(
                        PROVISIONING_ID,
                        COMPANY_ID,
                        SERVICE_ID,
                        CompanyServiceStatus.ENABLED,
                        3L,
                        2L
                )
        );

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"2\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content("""
                                {
                                    "status": "ENABLED",
                                    "reason": "Approved restoration"
                                }
                                """)
                )
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"3\""))
                .andExpect(jsonPath("$.data.status").value("ENABLED"))
                .andExpect(jsonPath("$.data.version").value(3))
                .andExpect(jsonPath("$.data.epoch").value(2));

        verify(maintenanceService).maintain(
                COMPANY_ID,
                PROVISIONING_ID,
                new CompanyServiceMaintenanceCommand(
                        CompanyServiceStatus.ENABLED,
                        "Approved restoration"
                ),
                2L,
                CORRELATION_ID
        );
    }

    /**
     * Missing or repeated command keys must fail
     * before accessing production receipts.
     */
    @Test
    void shouldRejectMissingIdempotencyKey() throws Exception {

        mvc.perform(
                        post(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(creationBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectDuplicateIdempotencyKeys() throws Exception {

        mvc.perform(
                        post(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY, "another-key")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(creationBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    /**
     * Invalid JSON must never reach the mutation service.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                    "'{'|400",
                    "'[]'|400",
                    "'{\"serviceId\":\"x\",\"serviceId\":\"y\",\"reason\":\"Approved reason\"}'|400",
                    "'{\"bankId\":\"external-bank\",\"reason\":\"Approved reason\"}'|400",
                    "'{\"reason\":\"Approved reason\"}'|422",
                    "'{\"serviceId\":123,\"reason\":\"Approved reason\"}'|422",
                    "'{\"serviceId\":\"invalid-uuid\",\"reason\":\"Approved reason\"}'|422"
            }
    )
    void shouldRejectInvalidCreationBodies(
            String body,
            int expectedStatus
    ) throws Exception {

        mvc.perform(
                        post(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(body)
                )
                .andExpect(status().is(expectedStatus));

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                    "'{\"status\":\"SUSPENDED\",\"status\":\"ENABLED\",\"reason\":\"Approved reason\"}'|400",
                    "'{\"status\":\"SUSPENDED\",\"epoch\":3,\"reason\":\"Approved reason\"}'|400",
                    "'{\"status\":\"RETIRED\",\"reason\":\"Approved reason\"}'|422",
                    "'{\"status\":false,\"reason\":\"Approved reason\"}'|422",
                    "'{\"status\":\"ENABLED\",\"reason\":\"abc\"}'|422"
            }
    )
    void shouldRejectInvalidMaintenanceBodies(
            String body,
            int expectedStatus
    ) throws Exception {

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(body)
                )
                .andExpect(status().is(expectedStatus));

        verifyNoInteractions(
                creationService,
                maintenanceService
        );
    }

    @Test
    void shouldRejectMissingIfMatch() throws Exception {

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(suspensionBody())
                )
                .andExpect(status().is(428));

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void shouldRejectWeakIfMatch() throws Exception {

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "W/\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(suspensionBody())
                )
                .andExpect(status().isBadRequest());

        verifyNoInteractions(maintenanceService);
    }

    @Test
    void shouldRejectStaleVersion() throws Exception {

        when(maintenanceService.maintain(
                any(),
                any(),
                any(),
                anyLong(),
                any()
        )).thenThrow(
                new OptimisticLockException("Stale version")
        );

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(suspensionBody())
                )
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.error.code")
                        .value("PRECONDITION_FAILED"));
    }

    @Test
    void shouldRejectUnchangedStatus() throws Exception {

        when(maintenanceService.maintain(
                any(),
                any(),
                any(),
                anyLong(),
                any()
        )).thenThrow(
                new CompanyServiceNoChangeException(
                        "No lifecycle changes requested"
                )
        );

        mvc.perform(
                        patch(ITEM_URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("If-Match", "\"1\"")
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(suspensionBody())
                )
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code")
                        .value("VALIDATION_FAILED"));
    }

    /**
     * Verify every existing business-policy reason
     * against its intended safe HTTP response.
     */
    @ParameterizedTest
    @CsvSource({
            "RESOURCE_NOT_FOUND,404",
            "INVALID_COMPANY_STATUS,409",
            "INACTIVE_BANK_SERVICE,409",
            "UNSUPPORTED_SERVICE_SCOPE,422",
            "DUPLICATE_PROVISIONING,409"
    })
    void shouldMapPolicyFailure(
            String reason,
            int expectedStatus
    ) throws Exception {

        when(creationService.create(
                any(),
                any(),
                anyString(),
                any()
        )).thenThrow(
                new CompanyServicePolicyException(
                        CompanyServicePolicyException
                                .Reason.valueOf(reason)
                )
        );

        mvc.perform(
                        post(URL)
                                .contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", KEY)
                                .requestAttr(
                                        CorrelationIdFilter.ATTRIBUTE_NAME,
                                        CORRELATION_ID.toString()
                                )
                                .content(creationBody())
                )
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.error.correlationId")
                        .value(CORRELATION_ID.toString()));
    }
}