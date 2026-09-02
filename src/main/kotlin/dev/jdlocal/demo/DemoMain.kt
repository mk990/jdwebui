package dev.jdlocal.demo

import dev.jdlocal.server.LocalWebServer
import java.util.concurrent.CountDownLatch

fun main(args: Array<String>) {
    val port = args.firstOrNull()?.toIntOrNull() ?: LocalWebServer.DEFAULT_PORT
    val host = args.getOrNull(1)?.trim()?.takeIf(String::isNotEmpty) ?: LocalWebServer.DEFAULT_HOST
    val server = LocalWebServer(InMemoryGateway(), port, host)
    server.start()
    Runtime.getRuntime().addShutdownHook(Thread { server.close() })
    println("JD Local Web UI demo is running at http://$host:${server.boundPort}")
    CountDownLatch(1).await()
}
