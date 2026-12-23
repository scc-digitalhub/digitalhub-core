/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audit.config;

import io.micrometer.tracing.Tracer;
import it.smartcommunitylabdhub.audit.AuditSink;
import it.smartcommunitylabdhub.audit.format.AuditRecordSerializer;
import it.smartcommunitylabdhub.audit.integrity.CheckpointSigner;
import it.smartcommunitylabdhub.audit.listener.AuditListener;
import it.smartcommunitylabdhub.audit.publisher.AuditPublisherImpl;
import it.smartcommunitylabdhub.audit.publisher.AuditRecordFactory;
import it.smartcommunitylabdhub.audit.sinks.FileAuditSink;
import it.smartcommunitylabdhub.authorization.utils.JWKUtils;
import it.smartcommunitylabdhub.commons.audit.AuditPublisher;
import java.nio.file.Path;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.integration.channel.QueueChannel;
import org.springframework.util.StringUtils;

/**
 * Audit trail wiring. With audit disabled producers get a publisher that records nothing.
 */
@Slf4j
@Configuration
@EnableConfigurationProperties(AuditProperties.class)
public class AuditConfig {

    public static final String SINK_FILE = "file";

    @Bean
    @ConditionalOnProperty(name = "audit.enabled", havingValue = "false")
    public AuditPublisher disabledAuditPublisher() {
        log.warn("audit trail disabled: no audit record is written");
        return event -> {};
    }

    @Configuration
    @ConditionalOnProperty(name = "audit.enabled", havingValue = "true", matchIfMissing = true)
    public static class Enabled {

        @Bean
        public QueueChannel auditChannel(AuditProperties properties) {
            return new QueueChannel(properties.getQueue().getCapacity());
        }

        @Bean
        public AuditRecordFactory auditRecordFactory(
            @Value("${application.name}") String instance,
            ObjectProvider<Tracer> tracer
        ) {
            AuditRecordFactory factory = new AuditRecordFactory(instance);
            factory.setTracer(tracer.getIfAvailable());
            return factory;
        }

        @Bean
        public AuditPublisherImpl auditPublisher(
            QueueChannel auditChannel,
            AuditRecordFactory auditRecordFactory,
            AuditProperties properties
        ) {
            return new AuditPublisherImpl(auditChannel, auditRecordFactory, properties.getQueue().getOfferTimeout());
        }

        @Bean
        @ConditionalOnProperty(name = "audit.sink.type", havingValue = SINK_FILE, matchIfMissing = true)
        public FileAuditSink fileAuditSink(AuditProperties properties) {
            AuditProperties.File file = properties.getSink().getFile();
            return new FileAuditSink(Path.of(file.getPath()), file.getRotateSize() * 1024 * 1024);
        }

        @Bean
        public AuditListener auditListener(
            QueueChannel auditChannel,
            ObjectProvider<AuditSink> sinks,
            AuditRecordFactory auditRecordFactory,
            AuditPublisherImpl auditPublisher,
            AuditProperties properties,
            ResourceLoader resourceLoader
        ) {
            //one sink: the file sink or the one of the configured provider
            AuditSink sink = sinks.getIfUnique();
            if (sink == null) {
                throw new IllegalStateException(
                    "no audit sink for type " + properties.getSink().getType() + ": configure audit.sink"
                );
            }

            AuditProperties.Integrity integrity = properties.getIntegrity();
            AuditListener listener = new AuditListener(
                auditChannel,
                sink,
                auditRecordFactory,
                new AuditRecordSerializer(Math.toIntExact(properties.getQueue().getMaxPayloadSize().toBytes())),
                signer(integrity.getKeystore(), resourceLoader),
                auditPublisher
            );
            listener.setCheckpointEvery(integrity.getCheckpointEvery());
            listener.setCheckpointInterval(integrity.getCheckpointInterval());
            listener.setCheckpointGrace(integrity.getCheckpointGrace());
            listener.setDrainTimeout(properties.getQueue().getDrainTimeout());
            return listener;
        }

        private static CheckpointSigner signer(AuditProperties.Keystore keystore, ResourceLoader resourceLoader) {
            if (keystore == null || !StringUtils.hasText(keystore.getPath())) {
                return null;
            }

            String path = keystore.getPath();
            if (!path.contains(":")) {
                //no protocol: a file
                path = "file:" + path;
            }
            Resource location = resourceLoader.getResource(path);
            CheckpointSigner signer = CheckpointSigner.of(JWKUtils.loadJwkSet(location), keystore.getKid());
            log.info("audit checkpoints signed with key {} ({})", signer.getKeyId(), signer.getAlgorithm());
            return signer;
        }
    }
}
