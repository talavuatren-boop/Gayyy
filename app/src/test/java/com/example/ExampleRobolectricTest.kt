package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Placeholder Robolectric test kept offline-safe; see MusicEngineTest for comprehensive engine tests.
 */
class ExampleRobolectricTest {

    @Test
    fun `app package namespace is preserved`() {
        assertEquals("com.example", ExampleRobolectricTest::class.java.packageName)
    }
}
