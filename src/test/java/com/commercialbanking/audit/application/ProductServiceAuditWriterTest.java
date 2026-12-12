package com.commercialbanking.audit.application;

import com.commercialbanking.audit.api.ProductServiceChangedAudit;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.CompatibilityState;
import com.commercialbanking.audit.api.ProductServiceChangedAudit.EligibilityChange;

import com.commercialbanking.audit.infrastructure.persistence.AuditLogRepository;

import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Verifies compatibility audit orchestration.
 *
 * Requirements: FR-038 and BR-038.
 *
 * These unit tests verify repository interaction,
 * individual audit identity generation and failure
 * propagation.
 *
 * Actual transaction rollback is verified separately
 * through PostgreSQL integration tests.
 */
class ProductServiceAuditWriterTest {

    private static final UUID BANK_ID =
            UUID.randomUUID();

    private static final UUID COMPATIBILITY_ID =
            UUID.randomUUID();

    private static final UUID PRODUCT_ID =
            UUID.randomUUID();

    private static final UUID SERVICE_ID =
            UUID.randomUUID();

    private static final UUID CORRELATION_ID =
            UUID.randomUUID();

    private static final String ACTOR =
            "bank-admin:" + UUID.randomUUID();

    private static final Instant EVENT_AT =
            Instant.parse("2026-12-10T14:05:00Z");

    private static final String REASON =
            "Approved compatibility decision";

    private final AuditLogRepository repository =
            mock(AuditLogRepository.class);

    private final AuditWriter writer =
            new AuditWriter(repository);

    /**
     * Creates validated compatibility audit evidence.
     */
    private ProductServiceChangedAudit event(

            CompatibilityState before,

            CompatibilityState after,

            List<EligibilityChange> affected

    ) {

        return new ProductServiceChangedAudit(

                BANK_ID,

                ACTOR,

                COMPATIBILITY_ID,

                PRODUCT_ID,

                SERVICE_ID,

                CORRELATION_ID,

                EVENT_AT,

                REASON,

                before,

                after,

                affected
        );
    }

    /**
     * Generates evidence for one affected company.
     */
    private EligibilityChange eligibilityChange() {

        return new EligibilityChange(

                UUID.randomUUID(),

                UUID.randomUUID(),

                1L,

                2L,

                1L,

                2L
        );
    }

    /**
     * Creation produces exactly one bank-level audit.
     */
    @Test
    void shouldAppendCreationAuditOnly() {

        var event = event(

                null,

                new CompatibilityState(true, 1L),

                List.of()
        );

        writer.appendProductServiceChangeSuccess(event);

        verify(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        verify(repository, never())
                .insertEligibilityWithdrawn(

                        any(),

                        any(),

                        any()
                );

        verifyNoMoreInteractions(repository);
    }

    /**
     * Withdrawal must append the parent audit followed
     * by one child audit for each affected eligibility.
     */
    @Test
    void shouldAppendParentAndAllEligibilityAudits() {

        var first = eligibilityChange();

        var second = eligibilityChange();

        var event = event(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of(first, second)
        );

        writer.appendProductServiceChangeSuccess(event);

        var ordered = inOrder(repository);

        ordered.verify(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        ordered.verify(repository)
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(first)
                );

        ordered.verify(repository)
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(second)
                );

        ordered.verifyNoMoreInteractions();
    }

    /**
     * Every audit row must have its own generated UUID.
     *
     * The correlation ID remains shared through
     * the original immutable event.
     */
    @Test
    void shouldGenerateDistinctAuditIdentifiers() {

        var event = event(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of(
                        eligibilityChange(),
                        eligibilityChange()
                )
        );

        writer.appendProductServiceChangeSuccess(event);

        ArgumentCaptor<UUID> parentId =
                ArgumentCaptor.forClass(UUID.class);

        ArgumentCaptor<UUID> childIds =
                ArgumentCaptor.forClass(UUID.class);

        verify(repository)
                .insertProductServiceChanged(

                        parentId.capture(),

                        same(event)
                );

        verify(repository, times(2))
                .insertEligibilityWithdrawn(

                        childIds.capture(),

                        same(event),

                        any(EligibilityChange.class)
                );

        var allIds = new HashSet<>(
                childIds.getAllValues()
        );

        allIds.add(parentId.getValue());

        assertEquals(
                3,
                allIds.size()
        );

        assertFalse(allIds.contains(null));
    }

    /**
     * A valid withdrawal may have no downstream
     * eligibility changes.
     */
    @Test
    void shouldAppendWithdrawalWithoutChildAudits() {

        var event = event(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of()
        );

        writer.appendProductServiceChangeSuccess(event);

        verify(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        verifyNoMoreInteractions(repository);
    }

    /**
     * Restoration must not append child withdrawal
     * or automatic eligibility restoration audits.
     */
    @Test
    void shouldAppendRestorationAuditOnly() {

        var event = event(

                new CompatibilityState(false, 2L),

                new CompatibilityState(true, 3L),

                List.of()
        );

        writer.appendProductServiceChangeSuccess(event);

        verify(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        verifyNoMoreInteractions(repository);
    }

    /**
     * Failure of the primary compatibility audit
     * must prevent further audit processing.
     */
    @Test
    void shouldPropagateParentAuditFailure() {

        var event = event(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of(
                        eligibilityChange()
                )
        );

        var failure = new DataAccessResourceFailureException(
                "Simulated parent audit failure"
        );

        doThrow(failure)
                .when(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        var actual = assertThrowsExactly(

                DataAccessResourceFailureException.class,

                () -> writer
                        .appendProductServiceChangeSuccess(event)
        );

        assertSame(
                failure,
                actual
        );

        verify(repository, never())
                .insertEligibilityWithdrawn(

                        any(),

                        any(),

                        any()
                );
    }

    /**
     * Failure during child audit persistence must
     * propagate immediately.
     *
     * No later child audit should be attempted.
     */
    @Test
    void shouldPropagateChildAuditFailure() {

        var first = eligibilityChange();

        var second = eligibilityChange();

        var third = eligibilityChange();

        var event = event(

                new CompatibilityState(true, 1L),

                new CompatibilityState(false, 2L),

                List.of(first, second, third)
        );

        var failure = new DataAccessResourceFailureException(
                "Simulated child audit failure"
        );

        doThrow(failure)
                .when(repository)
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(second)
                );

        var actual = assertThrowsExactly(

                DataAccessResourceFailureException.class,

                () -> writer
                        .appendProductServiceChangeSuccess(event)
        );

        assertSame(
                failure,
                actual
        );

        var ordered = inOrder(repository);

        ordered.verify(repository)
                .insertProductServiceChanged(

                        any(UUID.class),

                        same(event)
                );

        ordered.verify(repository)
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(first)
                );

        ordered.verify(repository)
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(second)
                );

        verify(repository, never())
                .insertEligibilityWithdrawn(

                        any(UUID.class),

                        same(event),

                        same(third)
                );

        verifyNoMoreInteractions(repository);
    }

    /**
     * Missing audit evidence must fail before any
     * persistence operation is attempted.
     */
    @Test
    void shouldRejectMissingAuditEvent() {

        assertThrowsExactly(

                NullPointerException.class,

                () -> writer
                        .appendProductServiceChangeSuccess(null)
        );

        verifyNoInteractions(repository);
    }
}