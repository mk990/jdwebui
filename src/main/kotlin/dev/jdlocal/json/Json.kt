package dev.jdlocal.json

import dev.jdlocal.domain.*
import dev.jdlocal.jdownloader.UpdateStatus

object Json {
    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean, is Number -> value.toString()
        is Enum<*> -> quote(value.name.lowercase())
        is LongArray -> value.joinToString(prefix = "[", postfix = "]")
        is Array<*> -> value.joinToString(prefix = "[", postfix = "]") { stringify(it) }
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]") { stringify(it) }
        is Map<*, *> -> value.entries.joinToString(prefix = "{", postfix = "}") { quote(it.key.toString()) + ":" + stringify(it.value) }
        is UpdateStatus -> stringify(linkedMapOf(
            "available" to value.available, "checking" to value.checking, "updaterReady" to value.updaterReady,
            "jdRevision" to value.jdRevision, "launcherRevision" to value.launcherRevision,
        ))
        is QueueSnapshot -> stringify(linkedMapOf(
            "view" to value.view, "controllerState" to value.controllerState, "paused" to value.paused,
            "collecting" to value.collecting, "speed" to value.speed, "packages" to value.packages,
            "generatedAt" to value.generatedAt,
        ))
        is PackageItem -> stringify(linkedMapOf(
            "id" to value.id, "name" to value.name, "saveTo" to value.saveTo, "enabled" to value.enabled,
            "running" to value.running, "finished" to value.finished, "bytesLoaded" to value.bytesLoaded,
            "bytesTotal" to value.bytesTotal, "speed" to value.speed, "eta" to value.eta,
            "status" to value.status, "hosts" to value.hosts, "links" to value.links,
        ))
        is LinkItem -> stringify(linkedMapOf(
            "id" to value.id, "packageId" to value.packageId, "name" to value.name, "host" to value.host,
            "status" to value.status, "url" to value.url, "enabled" to value.enabled, "running" to value.running,
            "finished" to value.finished, "bytesLoaded" to value.bytesLoaded, "bytesTotal" to value.bytesTotal,
            "speed" to value.speed, "eta" to value.eta,
        ))
        else -> quote(value.toString())
    }

    fun parseObject(text: String): Map<String, Any?> {
        val parser = Parser(text)
        val result = parser.value() as? Map<*, *> ?: throw IllegalArgumentException("Expected a JSON object")
        parser.requireEnd()
        @Suppress("UNCHECKED_CAST")
        return result as Map<String, Any?>
    }

    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 32) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private class Parser(private val source: String) {
        private var index = 0

        fun value(): Any? {
            whitespace()
            if (index >= source.length) fail("Unexpected end of JSON")
            return when (source[index]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        fun requireEnd() { whitespace(); if (index != source.length) fail("Unexpected trailing content") }

        private fun obj(): Map<String, Any?> {
            index++
            val result = linkedMapOf<String, Any?>()
            whitespace()
            if (take('}')) return result
            while (true) {
                whitespace()
                if (index >= source.length || source[index] != '"') fail("Expected object key")
                val key = string()
                whitespace()
                if (!take(':')) fail("Expected ':'")
                result[key] = value()
                whitespace()
                if (take('}')) return result
                if (!take(',')) fail("Expected ','")
            }
        }

        private fun array(): List<Any?> {
            index++
            val result = mutableListOf<Any?>()
            whitespace()
            if (take(']')) return result
            while (true) {
                result += value()
                whitespace()
                if (take(']')) return result
                if (!take(',')) fail("Expected ','")
            }
        }

        private fun string(): String {
            index++
            val result = StringBuilder()
            while (index < source.length) {
                val c = source[index++]
                if (c == '"') return result.toString()
                if (c != '\\') { result.append(c); continue }
                if (index >= source.length) fail("Incomplete escape")
                when (val escaped = source[index++]) {
                    '"', '\\', '/' -> result.append(escaped)
                    'b' -> result.append('\b')
                    'f' -> result.append('\u000c')
                    'n' -> result.append('\n')
                    'r' -> result.append('\r')
                    't' -> result.append('\t')
                    'u' -> {
                        if (index + 4 > source.length) fail("Incomplete unicode escape")
                        result.append(source.substring(index, index + 4).toInt(16).toChar())
                        index += 4
                    }
                    else -> fail("Invalid escape: $escaped")
                }
            }
            fail("Unterminated string")
        }

        private fun number(): Number {
            val start = index
            while (index < source.length && source[index] in "-+0123456789.eE") index++
            if (start == index) fail("Expected value")
            val raw = source.substring(start, index)
            return if (raw.contains('.') || raw.contains('e', true)) raw.toDouble() else raw.toLong()
        }

        private fun <T> literal(token: String, value: T): T {
            if (!source.startsWith(token, index)) fail("Expected '$token'")
            index += token.length
            return value
        }

        private fun take(char: Char): Boolean = if (index < source.length && source[index] == char) { index++; true } else false
        private fun whitespace() { while (index < source.length && source[index].isWhitespace()) index++ }
        private fun fail(message: String): Nothing = throw IllegalArgumentException("$message at character $index")
    }
}

fun Map<String, Any?>.string(name: String): String? = this[name] as? String
fun Map<String, Any?>.boolean(name: String, default: Boolean = false): Boolean = this[name] as? Boolean ?: default
fun Map<String, Any?>.longs(name: String): LongArray = (this[name] as? List<*>)?.mapNotNull { (it as? Number)?.toLong() }?.toLongArray() ?: longArrayOf()
