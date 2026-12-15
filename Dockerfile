FROM eclipse-temurin:17-jre-jammy AS java
FROM node:22-bookworm-slim

LABEL org.opencontainers.image.title="Wheel telemetry compression system" \
      org.opencontainers.image.version="2.6-docker" \
      org.opencontainers.image.source="https://github.com/chendian444/first-repo/tree/runnable-clean"

ENV JAVA_HOME=/opt/java/openjdk \
    PATH=/opt/java/openjdk/bin:$PATH \
    NODE_ENV=production \
    WHEEL_ROLE=all \
    WHEEL_DATA_DIR=/data \
    WHEEL_JAVA_MAX_HEAP=768m
COPY --from=java /opt/java/openjdk /opt/java/openjdk
WORKDIR /app
RUN mkdir -p /app/backend /data && chown node:node /data
COPY --chown=node:node runtime/wheel-replay-system.jar ./runtime/wheel-replay-system.jar
COPY --chown=node:node frontend/dist ./frontend/dist
COPY --chown=node:node bridge/src ./bridge/src
COPY --chown=node:node bridge/node_modules ./bridge/node_modules
COPY --chown=node:node docker/*.mjs ./docker/
USER node
EXPOSE 18080/tcp 18090/tcp 9010/udp 19031/udp
HEALTHCHECK --interval=15s --timeout=8s --start-period=360s --retries=3 \
  CMD ["node", "docker/healthcheck.mjs"]
ENTRYPOINT ["node", "docker/entrypoint.mjs"]
