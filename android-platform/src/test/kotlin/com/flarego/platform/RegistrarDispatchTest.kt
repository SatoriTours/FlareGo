package com.flarego.platform

import com.flarego.core.cloudflare.HttpRequest
import com.flarego.core.model.CloudException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import kotlin.test.*

class RegistrarDispatchTest {
    @Test fun ioWorkerChecksAdmissionBeforeFirstWireByte() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(202)); server.start()
            val transport = testTransport(server)
            val request = HttpRequest("POST", "/accounts/test/registrar/registrations", "{}")
            val current = AtomicBoolean(true)
            val waiting = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val caller = Thread.currentThread()
            val attempt = async(start = CoroutineStart.UNDISPATCHED) {
                assertFailsWith<CloudException> {
                    transport.executeAtDispatch(request) {
                        assertNotSame(caller, Thread.currentThread())
                        waiting.countDown()
                        check(resume.await(5, TimeUnit.SECONDS))
                        if (!current.get()) throw CloudException("连接已变化")
                    }
                }
            }
            try {
                assertTrue(waiting.await(5, TimeUnit.SECONDS))
                assertEquals(0, server.requestCount)
                current.set(false)
            } finally { resume.countDown() }
            attempt.await()
            assertEquals(0, server.requestCount)
            assertEquals(202, transport.executeAtDispatch(request) {}.status)
            assertEquals(1, server.requestCount)
        }
    }
}
