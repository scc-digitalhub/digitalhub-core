/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import it.smartcommunitylabdhub.audit.AuditInitiator;
import it.smartcommunitylabdhub.audit.AuditRecord;
import it.smartcommunitylabdhub.audit.publisher.AuditPublisherImpl;
import it.smartcommunitylabdhub.audit.publisher.AuditRecordFactory;
import it.smartcommunitylabdhub.authorization.model.UserAuthentication;
import it.smartcommunitylabdhub.authorization.owner.DelegatedSecurityContext;
import it.smartcommunitylabdhub.commons.audit.AuditEvent;
import it.smartcommunitylabdhub.commons.audit.EntityAuditEvent;
import it.smartcommunitylabdhub.commons.audit.EntityAuditPublisher;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.integration.channel.QueueChannel;
import org.springframework.messaging.Message;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

@ExtendWith(OutputCaptureExtension.class)
class AuditPublisherTest {

    private static final String USER = "0" + "1".repeat(25);
    private static final String OTHER = "0" + "2".repeat(25);

    private final QueueChannel channel = new QueueChannel(10);
    private final AuditRecordFactory factory = new AuditRecordFactory(Fixtures.INSTANCE);
    private final AuditPublisherImpl publisher = new AuditPublisherImpl(channel, factory, Duration.ofMillis(50));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private AuditRecord published() {
        Message<?> m = channel.receive(0);
        assertThat(m).as("published record").isNotNull();
        return (AuditRecord) m.getPayload();
    }

    private static UserAuthentication user(String id, String flow) {
        UserAuthentication auth = new UserAuthentication(id, "name-" + id, null, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        auth.setFlow(flow);
        return auth;
    }

    //a proxy of a caller, as spring names them
    static class Caller$$SpringCGLIB$$0 {

        void call(AuditPublisherImpl publisher) {
            publisher.publish(Fixtures.event("test.done", "t1"));
        }
    }

    @Test
    void senderIsTheCallerProxySuffixStripped() {
        new Caller$$SpringCGLIB$$0().call(publisher);
        AuditRecord record = published();
        assertThat(record.sender().className()).isEqualTo(AuditPublisherTest.class.getName() + "$Caller");
        assertThat(record.sender().packageName()).isEqualTo("it.smartcommunitylabdhub.audittests");

        Runnable lambda = () -> publisher.publish(Fixtures.event("test.done", "t1"));
        lambda.run();
        assertThat(published().sender().className()).isEqualTo(AuditPublisherTest.class.getName());

        //a method reference handed to a helper (as identity events do): the producer, not the helper, is the sender
        new Helper().publish(Fixtures.event("test.done", "t1"), publisher::publish);
        assertThat(published().sender().className()).isEqualTo(AuditPublisherTest.class.getName());
    }

    //a helper of another package running the producer's publish: never the sender
    static class Helper {

        void publish(AuditEvent<?, ?> event, java.util.function.Consumer<AuditEvent<?, ?>> publish) {
            publish.accept(event);
        }
    }

    @Test
    void envelope() {
        publisher.publish(Fixtures.event("test.done", "t1"));
        AuditRecord record = published();
        assertThat(record.instance()).isEqualTo(Fixtures.INSTANCE);
        assertThat(record.id()).matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
        assertThat(record.project()).isNull();
        assertThat(record.event().getType()).isEqualTo("test.done");
    }

    @Test
    void initiatorOfADirectUser() {
        SecurityContextHolder.getContext().setAuthentication(user(USER, UserAuthentication.FLOW_PAT));
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().initiator()).isEqualTo(new AuditInitiator(USER, USER, "pat"));
    }

    @Test
    void initiatorOfADelegatedActor() {
        UserAuthentication actor = user(USER, UserAuthentication.FLOW_OIDC);
        UserAuthentication owner = user(OTHER, null);
        SecurityContextHolder.setContext(new DelegatedSecurityContext(owner, actor.getName(), actor));
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().initiator()).isEqualTo(new AuditInitiator(USER, OTHER, "oidc"));

        //no actor authentication: the owner acts
        SecurityContextHolder.setContext(new DelegatedSecurityContext(owner, "someone"));
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().initiator()).isEqualTo(new AuditInitiator(OTHER, OTHER, "internal"));
    }

    @Test
    void initiatorOfOtherAuthentications() {
        //no authentication
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().initiator()).isEqualTo(new AuditInitiator("system", "system", "internal"));

        //open mode
        SecurityContextHolder.setContext(
            new SecurityContextImpl(new AnonymousAuthenticationToken("k", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))))
        );
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().initiator()).isEqualTo(new AuditInitiator("anonymous", "anonymous", "anonymous"));

        //not a core identity: never its name
        Authentication other = new UsernamePasswordAuthenticationToken("alice@example.org", null, List.of());
        SecurityContextHolder.setContext(new SecurityContextImpl(other));
        publisher.publish(Fixtures.event("t", "1"));
        AuditInitiator initiator = published().initiator();
        assertThat(initiator).isEqualTo(new AuditInitiator("unknown", "unknown", "unknown"));
    }

    @Test
    void traceAlwaysPresent() {
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().trace().traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-00");

        factory.setTracer(Tracer.NOOP);
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().trace().traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-00").doesNotContain("00000000000000000000000000000000");

        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext ctx = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(ctx);
        when(ctx.traceId()).thenReturn(Fixtures.TRACE.traceId());
        when(ctx.spanId()).thenReturn(Fixtures.TRACE.spanId());
        factory.setTracer(tracer);
        publisher.publish(Fixtures.event("t", "1"));
        assertThat(published().trace()).isEqualTo(Fixtures.TRACE);
    }

    @Test
    void entityPublisherSetsTargetKindAndProject() {
        EntityAuditPublisher<Widget> widgets = publisher.forType(Widget.class);
        widgets.publish("widget.created", new Widget("w1", "widget+run", "prj1"), "ok", new Fixtures.Payload("w1", 1));
        AuditRecord record = published();
        assertThat(record.project()).isEqualTo("prj1");
        assertThat(record.event()).isInstanceOf(EntityAuditEvent.class);
        assertThat(((EntityAuditEvent<?, ?>) record.event()).getKind()).isEqualTo("widget+run");
        assertThat(record.event().getTarget().id()).isEqualTo("w1");
        assertThat(record.event().getTarget().type()).isEqualTo(Widget.class);
        assertThat(record.sender().className()).isEqualTo(AuditPublisherTest.class.getName());
    }

    @Test
    void neverThrows(CapturedOutput output) {
        QueueChannel full = new QueueChannel(1);
        AuditPublisherImpl small = new AuditPublisherImpl(full, factory, Duration.ofMillis(20));
        small.publish(Fixtures.event("t", "1"));
        assertThatCode(() -> small.publish(Fixtures.event("t", "2"))).doesNotThrowAnyException();
        assertThat(output).contains("dropped: channel full");
        assertThat(full.getQueueSize()).isEqualTo(1);

        assertThatCode(() -> publisher.publish(null)).doesNotThrowAnyException();
        assertThat(output).contains("audit event missing");

        EntityAuditPublisher<Widget> widgets = publisher.forType(Widget.class);
        assertThatCode(() -> widgets.publish("w", null, "ok", new Fixtures.Payload("x", 1))).doesNotThrowAnyException();
        //no kind: invalid event
        assertThatCode(() -> widgets.publish("w", new Widget("w1", null, "p"), "ok", new Fixtures.Payload("x", 1))).doesNotThrowAnyException();
        assertThat(channel.getQueueSize()).isZero();

        publisher.close();
        publisher.publish(Fixtures.event("t", "3"));
        assertThat(output).contains("dropped: audit trail stopped");
        assertThat(channel.getQueueSize()).isZero();
    }
}
