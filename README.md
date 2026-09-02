# JD Local Web UI

A modern, self-contained Web UI and HTTP API that runs **inside JDownloader**. It is inspired by the small embedded-server approach of [JDHttpAPI](https://github.com/nemec/JDHttpAPI) and the queue-focused experience of [MyJDownloader](https://my.jdownloader.org/), without any cloud dependency or authentication.

The extension serves the UI and API from `http://127.0.0.1:3129` by default. Its bind host and port are configurable in JDownloader under **Settings → Extension Modules → JD Local Web UI**. It supports:

- download and LinkGrabber package/link views;
- live speed, progress, remaining bytes, status, and ETA;
- add links with package, destination, and auto-start options;
- start, stop, pause, and resume;
- enable, disable, remove, force-start, and move-to-downloads actions;
- check for updates and open JDownloader 2's native updater;
- extract selected archives with optional passwords and destination folders;
- configure native General and Archive Extractor settings from the WebUI;
- create and edit native Scheduler entries, including once, hourly, weekday, and interval timing;
- manage JDownloader download accounts with write-only passwords, validity checks, traffic, and expiry status;
- create, edit, and prioritize HTTP/HTTPS/SOCKS proxy connections without returning stored passwords;
- right-click package and file actions, including archive extraction;
- mobile-first Vue 3 and Tailwind CSS 4 UI with light, dark, and system themes;
- opt-in browser notifications for completed downloads, failures, and available updates;
- a demo backend and automated API/browser smoke path.

## Security model

There is deliberately **no authentication**. The default bind host is loopback-only, browser writes from foreign origins are rejected, writes must be JSON, request bodies are limited, and the UI ships a restrictive Content Security Policy. Keep the default `127.0.0.1` unless you intentionally accept the risk of unauthenticated LAN access. Do not expose it to the Internet.

## Try it without JDownloader

```bash
./gradlew run
```

Open <http://127.0.0.1:3129>. The demo uses realistic in-memory queue data, and every UI operation goes through the same HTTP routes as the real extension.

## Build and test

Requirements: JDK 17+ and Bun to build; JDownloader with Java 8+ to run.

```bash
bun install
./gradlew clean test jar
./scripts/e2e-smoke.sh
```

The extension jar is written to `build/libs/JDLocalWebUI-1.0.0.jar`. The API contract is in [`docs/openapi.yaml`](docs/openapi.yaml).

## Install into JDownloader

1. Fully close JDownloader.
2. Build the jar.
3. Run the installer with your JDownloader application directory:

   ```bash
   ./scripts/install.sh /path/to/JDownloader
   ```

   For the Flatpak installation:

   ```bash
   ./scripts/install.sh ~/.var/app/org.jdownloader.JDownloader/data/jdownloader
   ```

4. Start JDownloader. The installer enables **JD Local Web UI** automatically.
5. Open <http://127.0.0.1:3129>. Configure or disable it under Settings → Extension Modules → JD Local Web UI.

The installer copies the jar and updates JDownloader's extension cache/installed list. Existing JSON files are backed up with a `.jdlocal.bak` suffix. JDownloader may regenerate its private extension cache after an update; rerun the installer if the extension disappears.

## Docker

The Docker image extends `jlesage/jdownloader-2`, so the extension runs inside a real JDownloader 2 process. It exposes the JDownloader browser desktop on port `5800` and JD Local Web UI on port `3129`. Inside Docker, JD Local binds to `0.0.0.0`; the normal desktop installer continues to default to `127.0.0.1`.

When the API is placed behind a reverse proxy, set `JDLOCAL_ALLOWED_ORIGINS` to a comma-separated list of exact browser origins (including scheme and port when non-default). Local loopback origins remain allowed automatically.

```bash
docker run -d \
  --name jdownloader-2 \
  -p 5800:5800 \
  -p 3129:3129 \
  -v ./jdownloader-config:/config \
  -v ./downloads:/output \
  -e JDLOCAL_ALLOWED_ORIGINS=https://jd.example.com \
  ghcr.io/OWNER/REPOSITORY:latest
```

The included GitHub Actions workflow builds `linux/amd64` and `linux/arm64` and publishes `latest`, commit SHA, and release-tag images to GHCR. The image startup hook installs the extension into the mounted `/config` before starting JDownloader.

## Architecture

The embedded client is a production Vue 3 bundle styled with Tailwind CSS 4; Gradle compiles it before packaging. `LocalWebServer` owns transport, routing, static assets, and request protections. `JDownloaderGateway` and `JDownloaderUpdateService` are the domain boundaries. The production adapters use reflection intentionally so the jar does not bundle or pin JDownloader internals that change through rolling releases. `InMemoryGateway` powers tests and the demo. The extension entry point lives under `org.jdownloader.extensions.jdlocalwebui`, matching JDownloader's runtime discovery convention.

JDownloader extension types under `src/main/java` are compilation shims only and are excluded from the release jar; the host provides the real classes at runtime.
