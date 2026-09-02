package dev.jdlocal.json

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JsonTest {
    @Test fun `parses request objects and escapes response strings`() {
        val parsed = Json.parseObject("""{"links":"https://example.test/a\nhttps://example.test/b","autoStart":true,"ids":[1,2]}""")
        assertEquals(true, parsed.boolean("autoStart"))
        assertEquals(longArrayOf(1, 2).toList(), parsed.longs("ids").toList())
        assertEquals("\"line\\nnext\"", Json.stringify("line\nnext"))
    }

    @Test fun `rejects malformed json`() {
        assertFailsWith<IllegalArgumentException> { Json.parseObject("{\"links\":}") }
        assertFailsWith<IllegalArgumentException> { Json.parseObject("[]") }
    }
}

