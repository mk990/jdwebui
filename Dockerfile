FROM oven/bun:1.3.12 AS web
WORKDIR /src
COPY package.json bun.lock tsconfig.json vite.config.ts ./
RUN bun install --frozen-lockfile
COPY frontend ./frontend
RUN bun run build:web

FROM gradle:8.7-jdk17 AS build
WORKDIR /src
COPY --chown=gradle:gradle . .
COPY --from=web --chown=gradle:gradle /src/src/main/resources/web ./src/main/resources/web
USER gradle
RUN gradle --no-daemon -PskipFrontend=true clean test jar

FROM jlesage/jdownloader-2:latest
USER root
RUN apk add --no-cache bash python3
COPY --from=build /src/build/libs/JDLocalWebUI-1.0.0.jar /opt/jdlocal/build/libs/JDLocalWebUI-1.0.0.jar
COPY scripts/install.sh /opt/jdlocal/scripts/install.sh
COPY docker/entrypoint.sh /opt/jdlocal/entrypoint.sh
RUN chmod 0755 /opt/jdlocal/entrypoint.sh /opt/jdlocal/scripts/install.sh
ENV JDLOCAL_BIND_HOST=0.0.0.0 \
    JDLOCAL_PORT=3129
EXPOSE 5800 5900 3129
ENTRYPOINT ["/opt/jdlocal/entrypoint.sh"]
