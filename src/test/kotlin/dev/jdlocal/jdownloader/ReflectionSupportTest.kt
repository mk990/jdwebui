package dev.jdlocal.jdownloader

import kotlin.test.Test
import kotlin.test.assertEquals

class ReflectionSupportTest {
    class Subject {
        var enabled: Boolean = false
        fun combine(prefix: String, ids: LongArray): String = prefix + ids.sum()
    }

    @Test fun `matches primitive setters and array arguments`() {
        val subject = Subject()
        ReflectionSupport.set(subject, "enabled", true)
        assertEquals(true, ReflectionSupport.get(subject, "enabled"))
        assertEquals("ids:6", ReflectionSupport.call(subject, "combine", "ids:", longArrayOf(1, 2, 3)))
    }
}

