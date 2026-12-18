# Layers follow the dependencies between modules: a change rebuilds only the
# step that contains it and the steps after it. Each step builds its modules
# without -am, so it can use only what the previous steps installed.
#
#   deps -> core -> entities -> frameworks -> providers -> runtimes -> components -> app
#   deps -> console (in parallel)          entities -> frontend (in parallel) -> app
#
# A module that changes step must be moved in its list below.

# Dependency descriptors only: the layers built from them are reused
# for as long as no pom.xml, package.json or yarn.lock changes.
FROM maven:3.9.16-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS descriptors
WORKDIR /src
COPY application application
COPY frontend frontend
COPY frameworks frameworks
COPY modules modules
COPY entities entities
COPY providers providers
COPY runtimes runtimes
COPY triggers triggers
COPY pom.xml pom.xml
RUN find . -type f ! -name pom.xml \
        ! -path ./frontend/console/package.json \
        ! -path ./frontend/console/yarn.lock -delete \
    && find . -type d -empty -delete

# Maven dependencies and plugins
FROM maven:3.9.16-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS deps
WORKDIR /tmp
COPY --from=descriptors /src /tmp
RUN mvn dependency:go-offline

# Console (web app): node, yarn, node_modules, then the production build
FROM deps AS console
RUN mvn -pl frontend frontend:install-node-and-yarn frontend:yarn@frontent-yarn-install
COPY frontend/console /tmp/frontend/console
RUN mvn -pl frontend 'frontend:yarn@frontend build'

# Core: builds on its own
FROM deps AS core
COPY modules/commons /tmp/modules/commons
COPY modules/authorization /tmp/modules/authorization
COPY modules/fsm /tmp/modules/fsm
COPY modules/component-files /tmp/modules/component-files
COPY modules/component-relationships /tmp/modules/component-relationships
COPY modules/component-search /tmp/modules/component-search
COPY modules/component-cloud /tmp/modules/component-cloud
COPY modules/component-templates /tmp/modules/component-templates
COPY modules/component-extensions /tmp/modules/component-extensions
COPY modules/component-metrics /tmp/modules/component-metrics
COPY modules/entity-base /tmp/modules/entity-base
# Tests of core modules read application resources (e.g. the H2 schema)
COPY application/src/main/resources /tmp/application/src/main/resources
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl modules/commons \
    -pl modules/authorization \
    -pl modules/fsm \
    -pl modules/component-files \
    -pl modules/component-relationships \
    -pl modules/component-search \
    -pl modules/component-cloud \
    -pl modules/component-templates \
    -pl modules/component-extensions \
    -pl modules/component-metrics \
    -pl modules/entity-base

# Entities, with the core modules that depend on them
FROM core AS entities
COPY entities /tmp/entities
COPY modules/runtime-base /tmp/modules/runtime-base
COPY modules/trigger-base /tmp/modules/trigger-base
COPY modules/component-logs /tmp/modules/component-logs
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl entities/entity-artifact \
    -pl entities/entity-dataitem \
    -pl entities/entity-function \
    -pl entities/entity-project \
    -pl entities/entity-run \
    -pl entities/entity-secret \
    -pl entities/entity-task \
    -pl entities/entity-model \
    -pl entities/entity-trigger \
    -pl entities/entity-workflow \
    -pl entities/entity-container-image \
    -pl modules/runtime-base \
    -pl modules/trigger-base \
    -pl modules/component-logs

# Frontend module (Java), with the console built in its own stage
FROM entities AS frontend
COPY frontend/src /tmp/frontend/src
COPY --from=console /tmp/frontend/console/dist /tmp/frontend/console/dist
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} -Dskip.installyarn -Dskip.yarn \
    -pl frontend

FROM entities AS frameworks
COPY frameworks /tmp/frameworks
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl frameworks/framework-k8s \
    -pl frameworks/framework-argo \
    -pl frameworks/framework-kaniko \
    -pl frameworks/framework-ray

FROM frameworks AS providers
COPY providers /tmp/providers
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl providers/credentials-provider-db \
    -pl providers/trinodb-provider \
    -pl providers/s3-provider \
    -pl providers/search-lucene \
    -pl providers/search-solr \
    -pl providers/cloud-rabbitmq \
    -pl providers/loki-logs-provider \
    -pl providers/prometheus-metrics-provider

FROM providers AS runtimes
COPY runtimes /tmp/runtimes
COPY triggers /tmp/triggers
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl runtimes/runtime-container \
    -pl runtimes/runtime-dbt \
    -pl runtimes/runtime-kfp \
    -pl runtimes/runtime-hera \
    -pl runtimes/runtime-python \
    -pl runtimes/runtime-ray \
    -pl runtimes/runtime-flower \
    -pl runtimes/runtime-model-serve \
    -pl runtimes/runtime-kubeai \
    -pl runtimes/runtime-servicegraph \
    -pl runtimes/runtime-tvm \
    -pl triggers/trigger-scheduler \
    -pl triggers/trigger-lifecycle

# Components: features on top of everything else
FROM runtimes AS components
COPY modules/component-labels /tmp/modules/component-labels
COPY modules/component-envoy-gateway /tmp/modules/component-envoy-gateway
COPY modules/component-container-images /tmp/modules/component-container-images
COPY modules/component-run-initializer /tmp/modules/component-run-initializer
COPY modules/component-autoscaler /tmp/modules/component-autoscaler
COPY modules/mcp /tmp/modules/mcp
COPY modules/proxy /tmp/modules/proxy
COPY modules/openmetadata-integration /tmp/modules/openmetadata-integration
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} install -DskipTests=${SKIP_TESTS} \
    -pl modules/component-labels \
    -pl modules/component-envoy-gateway \
    -pl modules/component-container-images \
    -pl modules/component-run-initializer \
    -pl modules/component-autoscaler \
    -pl modules/mcp \
    -pl modules/proxy \
    -pl modules/openmetadata-integration

FROM components AS app
COPY --from=frontend /root/.m2/repository/it/smartcommunitylabdhub/dh-console /root/.m2/repository/it/smartcommunitylabdhub/dh-console
COPY templates /tmp/templates
COPY application /tmp/application
ARG VER=SNAPSHOT
ARG SKIP_TESTS=false
RUN mvn -Drevision=${VER} package -DskipTests=${SKIP_TESTS} \
    -pl application

FROM maven:3.9.16-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS builder
ARG VER=SNAPSHOT
WORKDIR /tmp
COPY --from=app /tmp/application/target/core-${VER}.jar /tmp/
RUN java -Djarmode=layertools -jar core-${VER}.jar extract

FROM gcr.io/distroless/java21-debian12:nonroot@sha256:7e37784d94dccbf5ccb195c73b295f5ad00cd266512dfbac12eb9c3c28f8077d
ENV APP=core.jar
WORKDIR /app
LABEL org.opencontainers.image.source=https://github.com/scc-digitalhub/digitalhub-core
COPY --from=builder /tmp/dependencies/ ./
COPY --from=builder /tmp/snapshot-dependencies/ ./
COPY --from=builder /tmp/spring-boot-loader/ ./
COPY --from=builder /tmp/dh-dependencies/ ./
COPY --from=builder /tmp/application/ ./
EXPOSE 8080
ENTRYPOINT ["java", "-XX:InitialRAMPercentage=75.0", "-XX:MaxRAMPercentage=75.0", "org.springframework.boot.loader.launch.JarLauncher"]
