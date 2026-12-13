package com.example.creative

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

class HttpCallsTest {

    private fun slowServer(): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            try {
                Thread.sleep(15_000)
            } catch (_: InterruptedException) {
                return@createContext
            }
            try {
                ex.sendResponseHeaders(200, 2)
                ex.responseBody.use { it.write(byteArrayOf(1, 2)) }
            } catch (_: Exception) {
            }
        }
        server.start()
        return server
    }

    @Test
    fun `cancelling aborts the socket instead of waiting it out`() {
        val server = slowServer()
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder().url("http://127.0.0.1:${server.address.port}/").get().build()
            var delivered = false
            val started = System.currentTimeMillis()
            runBlocking {
                val job = launch(Dispatchers.IO) {
                    client.executeCancellable(req).close()
                    delivered = true
                }
                delay(500)
                job.cancelAndJoin()
                assertTrue("child job should be cancelled", job.isCancelled)
            }
            val elapsed = System.currentTimeMillis() - started
            assertFalse("cancelled call must not deliver", delivered)
            assertTrue("abort took too long: ${elapsed}ms", elapsed < 10_000)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `successful call returns normally`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            ex.sendResponseHeaders(200, 2)
            ex.responseBody.use { it.write(byteArrayOf(1, 2)) }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder().build()
            val req = Request.Builder().url("http://127.0.0.1:${server.address.port}/").get().build()
            runBlocking {
                client.executeCancellable(req).use { resp ->
                    assertTrue(resp.isSuccessful)
                    assertEquals(2, resp.body!!.bytes().size)
                }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `rethrowIfCancelled is silent when active, throws when cancelled`() {
        runBlocking { rethrowIfCancelled() }
        var thrown = false
        runBlocking {
            val job = launch {
                try {
                    delay(60_000)
                } catch (_: CancellationException) {
                    // Swallowed by a generic catch (like our clients do) —
                    // rethrowIfCancelled must re-raise it.
                    try {
                        rethrowIfCancelled()
                    } catch (_: CancellationException) {
                        thrown = true
                    }
                }
            }
            delay(50)
            job.cancelAndJoin()
        }
        assertTrue("expected CancellationException", thrown)
    }
}
