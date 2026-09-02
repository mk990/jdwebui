FROM oven/bun:1.3.12 AS web
WORKDIR /src
COPY package.json bun.lock tsconfig.json vite.config.ts ./
RUN bun install --frozen-lockfile
COPY frontend ./frontend
RUN bun run build:web

FROM --platform=$BUILDPLATFORM gradle:8.7-jdk17 AS build
WORKDIR /src
COPY --chown=gradle:gradle . .
COPY --from=web --chown=gradle:gradle /src/src/main/resources/web ./src/main/resources/web
ENV GRADLE_USER_HOME=/home/gradle/.gradle
RUN mkdir -p /home/gradle/.gradle && chown -R gradle:gradle /home/gradle/.gradle
RUN mkdir -p /src/.gradle && chown -R gradle:gradle /src/.gradle
RUN mkdir -p /src/build && chown -R gradle:gradle /src/build
USER gradle
# Tests run in .github/workflows/ci.yml. Keep the image stage focused on
# packaging so multi-architecture Docker builds do not duplicate the test job.
RUN gradle --no-daemon -PskipFrontend=true jar

FROM jlesage/jdownloader-2:latest
# jlesage/baseimage-gui uses a numeric UID 0 without a named `root` entry.
# Use its package helper instead of assuming a distro package manager layout.
USER 0
RUN add-pkg bash python3
COPY --from=build /src/build/libs/JDLocalWebUI-1.0.0.jar /opt/jdlocal/build/libs/JDLocalWebUI-1.0.0.jar
COPY scripts/install.sh /opt/jdlocal/scripts/install.sh
COPY docker/entrypoint.sh /opt/jdlocal/entrypoint.sh
RUN chmod 0755 /opt/jdlocal/entrypoint.sh /opt/jdlocal/scripts/install.sh
ENV JDLOCAL_BIND_HOST=0.0.0.0 \
    JDLOCAL_PORT=3129 \
    JDLOCAL_ALLOWED_ORIGINS=
EXPOSE 5800 5900 3129
ENTRYPOINT ["/opt/jdlocal/entrypoint.sh"]
