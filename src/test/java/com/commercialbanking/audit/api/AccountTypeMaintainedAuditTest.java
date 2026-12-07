package com.commercialbanking.audit.api;

import com.commercialbanking.audit.api
        .AccountTypeMaintainedAudit.ProductState;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for immutable account product maintenance
 * audit events and permitted state transitions.
 */
class AccountTypeMaintainedAuditTest {

    private static final Logger log =
            LoggerFactory.getLogger(
                    AccountTypeMaintainedAuditTest.class
            );

    /**
     * Verifies audit action selection for metadata changes.
     */
    @Test
    void createsProductUpdateAudit() {

        AccountTypeMaintainedAudit event = event(
                new ProductState(
                        "Commercial Checking", "ACTIVE", 1
                ),
                new ProductState(
                        "Business Checking", "ACTIVE", 2
                )
        );

        assertEquals(
                "ACCOUNT_TYPE.UPDATE",
                event.action()
        );

        assertEquals(
                "Commercial Checking",
                event.before().displayName()
        );

        assertEquals(
                "Business Checking",
                event.after().displayName()
        );

        assertEquals(1L, event.before().version());
        assertEquals(2L, event.after().version());

        log.info("Product metadata audit verified");
    }

    /**
     * Verifies that retirement is identified from the
     * actual lifecycle transition.
     */
    @Test
    void createsProductRetirementAudit() {

        AccountTypeMaintainedAudit event = event(
                new ProductState(
                        "Commercial Checking", "ACTIVE", 1
                ),
                new ProductState(
                        "Commercial Checking", "RETIRED", 2
                )
        );

        assertEquals(
                "ACCOUNT_TYPE.RETIRE",
                event.action()
        );

        assertEquals("ACTIVE", event.before().status());
        assertEquals("RETIRED", event.after().status());

        log.info("Product retirement audit verified");
    }

    /**
     * Rejects invalid optimistic-lock version transitions.
     */
    @Test
    void rejectsInvalidVersionTransition() {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(
                        new ProductState(
                                "Checking", "ACTIVE", 1
                        ),
                        new ProductState(
                                "Business Checking", "ACTIVE", 3
                        )
                )
        );

        log.info("Invalid audit version transition rejected");
    }

    /**
     * Verifies that unchanged business state is not
     * represented as an actual maintenance mutation.
     */
    @Test
    void rejectsUnchangedProductState() {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(
                        new ProductState(
                                "Checking", "ACTIVE", 1
                        ),
                        new ProductState(
                                "Checking", "ACTIVE", 2
                        )
                )
        );

        log.info("Unchanged product state rejected");
    }

    /**
     * Verifies that unsupported product reactivation
     * cannot be recorded as successful maintenance.
     */
    @Test
    void rejectsProductReactivation() {

        assertThrows(
                IllegalArgumentException.class,
                () -> event(
                        new ProductState(
                                "Checking", "RETIRED", 1
                        ),
                        new ProductState(
                                "Checking", "ACTIVE", 2
                        )
                )
        );

        log.info("Unsupported reactivation audit rejected");
    }

    /**
     * Verifies rejection of malformed audit snapshot fields.
     */
    @Test
    void rejectsInvalidProductSnapshot() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductState(
                        "Checking", "UNKNOWN", 1
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductState(
                        "Checking", "ACTIVE", 0
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> new ProductState(
                        "", "ACTIVE", 1
                )
        );

        log.info("Invalid product snapshots rejected");
    }

    /**
     * Creates synthetic audit evidence for unit testing.
     */
    private AccountTypeMaintainedAudit event(
            ProductState before,
            ProductState after
    ) {

        return new AccountTypeMaintainedAudit(
                UUID.randomUUID(),
                "bank-admin:" + UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Instant.now(),
                "Maintain account product catalog",
                before,
                after
        );
    }
}