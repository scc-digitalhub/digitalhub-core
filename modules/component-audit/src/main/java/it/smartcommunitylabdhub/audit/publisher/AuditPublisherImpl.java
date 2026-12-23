/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.publisher;

import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.AuditSender;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import it.smartcommunitylabdhub.commons.audit.EntityAuditPublisher;
import it.smartcommunitylabdhub.commons.models.base.BaseDTO;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.util.Assert;

/**
 * The only entry of the audit trail: builds the envelope in the caller's thread and hands it to the bounded audit
 * channel. Never throws: an event that can not be recorded is logged.
 */
@Slf4j
public class AuditPublisherImpl implements AuditPublisher {

    //frames of these packages are never the sender
    static final String AUDIT_PACKAGE = "it.smartcommunitylabdhub.audit";
    static final String CLIENT_PACKAGE = "it.smartcommunitylabdhub.commons.audit";

    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final MessageChannel channel;
    private final AuditRecordFactory factory;
    private final long timeout;

    private volatile boolean closed = false;

    public AuditPublisherImpl(MessageChannel channel, AuditRecordFactory factory, Duration offerTimeout) {
        Assert.notNull(channel, "channel is required");
        Assert.notNull(factory, "factory is required");
        Assert.isTrue(offerTimeout != null && !offerTimeout.isNegative(), "offer timeout can not be negative");
        this.channel = channel;
        this.factory = factory;
        this.timeout = offerTimeout.toMillis();
    }

    @Override
    public void publish(AuditEvent<?, ?> event) {
        publish(event, null);
    }

    /**
     * Publish with the project of the event (entity publishers)
     */
    public void publish(AuditEvent<?, ?> event, @Nullable String project) {
        if (event == null) {
            log.error("audit event missing, not recorded");
            return;
        }

        try {
            AuditRecord record = factory.create(event, project, sender());
            if (closed) {
                log.error("audit record {} {} dropped: audit trail stopped", record.id(), event.getType());
                return;
            }
            if (!channel.send(MessageBuilder.withPayload(record).build(), timeout)) {
                log.error("audit record {} {} dropped: channel full", record.id(), event.getType());
            }
        } catch (RuntimeException e) {
            log.error("audit event {} not recorded: {}", event.getType(), e.getMessage());
        }
    }

    /**
     * An entity publisher for the given type: target and kind from the dto, its project to the envelope
     */
    public <D extends BaseDTO> EntityAuditPublisher<D> forType(Class<D> type) {
        return new DefaultEntityAuditPublisher<>(type, this);
    }

    /**
     * Stop accepting records: anything published afterwards is logged as dropped
     */
    public void close() {
        this.closed = true;
    }

    /**
     * The caller of publish: the first frame outside the audit packages, proxy and lambda suffixes stripped
     */
    static AuditSender sender() {
        Class<?> caller = WALKER.walk(frames ->
            frames.map(StackWalker.StackFrame::getDeclaringClass).filter(c -> !internal(c)).findFirst().orElse(null)
        );
        if (caller == null) {
            return new AuditSender("unknown", "");
        }
        return new AuditSender(strip(caller.getName()), caller.getPackageName());
    }

    static boolean internal(Class<?> clazz) {
        String pkg = clazz.getPackageName();
        return within(pkg, AUDIT_PACKAGE) || within(pkg, CLIENT_PACKAGE);
    }

    private static boolean within(String pkg, String base) {
        return pkg.equals(base) || pkg.startsWith(base + ".");
    }

    //ex. Service$$SpringCGLIB$$0, Service$$Lambda/0x...
    static String strip(String name) {
        int i = name.indexOf("$$");
        return i > 0 ? name.substring(0, i) : name;
    }
}
