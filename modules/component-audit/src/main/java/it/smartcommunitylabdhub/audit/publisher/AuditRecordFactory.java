/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.publisher;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import it.smartcommunitylabdhub.audit.AuditInitiator;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.AuditSender;
import it.smartcommunitylabdhub.audit.AuditTrace;
import it.smartcommunitylabdhub.audit.utils.UuidV7;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.owner.DelegatedSecurityContext;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import org.springframework.lang.Nullable;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

/**
 * Builds the envelope of an event in the caller's thread: identity, initiator and trace are bound to the thread
 */
public class AuditRecordFactory {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private final String instance;
    private Tracer tracer;
    private Clock clock = Clock.systemUTC();

    public AuditRecordFactory(String instance) {
        Assert.hasText(instance, "instance is required");
        this.instance = instance;
    }

    public void setTracer(@Nullable Tracer tracer) {
        this.tracer = tracer;
    }

    public void setClock(Clock clock) {
        Assert.notNull(clock, "clock is required");
        this.clock = clock;
    }

    public String getInstance() {
        return instance;
    }

    public AuditRecord create(AuditEvent<?, ?> event, @Nullable String project, AuditSender sender) {
        Instant now = clock.instant();
        return new AuditRecord(
            UuidV7.of(now.toEpochMilli()).toString(),
            now,
            instance,
            sender,
            initiator(SecurityContextHolder.getContext()),
            trace(),
            project,
            event
        );
    }

    /**
     * Record of core itself (ex. checkpoints): system initiator, a fresh trace
     */
    public AuditRecord system(AuditEvent<?, ?> event, AuditSender sender) {
        Instant now = clock.instant();
        return new AuditRecord(
            UuidV7.of(now.toEpochMilli()).toString(),
            now,
            instance,
            sender,
            AuditInitiator.system(),
            fresh(),
            null,
            event
        );
    }

    /**
     * actor: the real user who asked (the delegating actor, otherwise the owner); owner: the authentication. Opaque
     * user ids only: an authentication that is not a core identity is unknown, never its name.
     */
    public static AuditInitiator initiator(@Nullable SecurityContext context) {
        Authentication owner = context != null ? context.getAuthentication() : null;
        if (owner == null) {
            return AuditInitiator.system();
        }

        Authentication actor = owner;
        if (context instanceof DelegatedSecurityContext delegated && delegated.getActorAuthentication() != null) {
            actor = delegated.getActorAuthentication();
        }

        return new AuditInitiator(id(actor), id(owner), flow(actor));
    }

    private static String id(Authentication auth) {
        if (auth instanceof AnonymousAuthenticationToken) {
            return AuditInitiator.ANONYMOUS;
        }
        if (auth instanceof UserAuthentication user && StringUtils.hasText(user.getId())) {
            return user.getId();
        }
        return AuditInitiator.UNKNOWN;
    }

    private static String flow(Authentication auth) {
        if (auth instanceof AnonymousAuthenticationToken) {
            return AuditInitiator.FLOW_ANONYMOUS;
        }
        if (auth instanceof UserAuthentication user) {
            return StringUtils.hasText(user.getFlow()) ? user.getFlow() : AuditInitiator.FLOW_INTERNAL;
        }
        return AuditInitiator.FLOW_UNKNOWN;
    }

    /**
     * The current span, otherwise a new trace: the trace is always present
     */
    private AuditTrace trace() {
        if (tracer != null) {
            Span span = tracer.currentSpan();
            AuditTrace current = span != null ? of(span.context()) : null;
            if (current != null) {
                return current;
            }
        }
        return fresh();
    }

    private AuditTrace fresh() {
        if (tracer != null) {
            //not started, never reported: only its ids are used
            AuditTrace next = of(tracer.nextSpan().context());
            if (next != null) {
                return next;
            }
        }
        return random();
    }

    @Nullable
    private static AuditTrace of(TraceContext ctx) {
        String traceId = ctx != null ? ctx.traceId() : null;
        String spanId = ctx != null ? ctx.spanId() : null;
        //invalid (noop) contexts carry zero ids
        if (
            traceId == null ||
            spanId == null ||
            !traceId.matches("[0-9a-f]{32}") ||
            !spanId.matches("[0-9a-f]{16}") ||
            traceId.matches("0+") ||
            spanId.matches("0+")
        ) {
            return null;
        }
        return new AuditTrace(traceId, spanId);
    }

    private static AuditTrace random() {
        byte[] trace = new byte[16];
        byte[] span = new byte[8];
        RANDOM.nextBytes(trace);
        RANDOM.nextBytes(span);
        return new AuditTrace(HEX.formatHex(trace), HEX.formatHex(span));
    }
}
