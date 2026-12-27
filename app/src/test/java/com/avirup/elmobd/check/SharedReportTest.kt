package com.avirup.elmobd.check

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SharedReportTest {
    @get:Rule val cache = TemporaryFolder()

    @Test fun preparesIndependentReportsOffTheCallingThread() = runBlocking {
        val caller = Thread.currentThread()
        val first = prepareReport("First → reply") {
            assertNotSame(caller, Thread.currentThread())
            cache.root
        }
        val second = prepareReport("Second") { cache.root }
        assertEquals(File(cache.root, "shared"), first.parentFile)
        assertEquals("First → reply", first.readText())
        assertEquals("Second", second.readText())
    }
}
