package family.bingo.host

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class HearthRelayClientTest {
    @Test fun connectsSubscribesPublishesAndReceivesMessagesUsingHearthV1Frames() {
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                val frame = JSONObject(text)
                when (frame.optString("t")) {
                    "hello" -> webSocket.send(
                        JSONObject()
                            .put("t", "welcome")
                            .put("protocol", 1)
                            .put("uuid", frame.optString("uuid"))
                            .put("server", JSONObject().put("id", "test").put("name", "Test").put("version", "test"))
                            .put("timetoken", "100")
                            .put("ts", 100)
                            .put("heartbeatIntervalMs", 10_000)
                            .put("presenceGraceMs", 5_000)
                            .put("maxPayloadBytes", 65_536)
                            .toString(),
                    )
                    "sub" -> {
                        val channels = frame.getJSONArray("channels")
                        val subscribed = JSONObject()
                        for (index in 0 until channels.length()) {
                            subscribed.put(channels.getString(index), JSONObject().put("timetoken", "101"))
                        }
                        webSocket.send(JSONObject().put("t", "subscribed").put("id", frame.optString("id")).put("channels", subscribed).toString())
                        webSocket.send(
                            JSONObject()
                                .put("t", "msg")
                                .put("channel", channels.getString(0))
                                .put("message", JSONObject().put("kind", "event").put("value", 42))
                                .put("from", JSONObject().put("uuid", "another-device"))
                                .put("timetoken", "102")
                                .put("ts", 102)
                                .toString(),
                        )
                    }
                    "pub" -> webSocket.send(
                        JSONObject()
                            .put("t", "puback")
                            .put("id", frame.optString("id"))
                            .put("channel", frame.optString("channel"))
                            .put("timetoken", "103")
                            .toString(),
                    )
                }
            }
        }))

        val connected = CountDownLatch(1)
        val received = CountDownLatch(1)
        val receivedMessage = AtomicReference<JSONObject?>()
        val receivedSender = AtomicReference<String?>()
        val client = HearthRelayClient(
            server.url("/").toString().replace("http://", "ws://"),
            "bf-host-device",
            null,
            { state, _ -> if (state == "connected") connected.countDown() },
            { _, message, sender ->
                receivedMessage.set(message)
                receivedSender.set(sender)
                received.countDown()
            },
        )

        try {
            client.connect()
            assertTrue("Hearth welcome was not received", connected.await(3, TimeUnit.SECONDS))
            client.subscribe("bf1.test-session").get(3, TimeUnit.SECONDS)
            assertTrue("Subscribed channel message was not delivered", received.await(3, TimeUnit.SECONDS))
            assertEquals(42, receivedMessage.get()!!.optInt("value"))
            assertEquals("another-device", receivedSender.get())

            val timetoken = client.publish(
                "bf1.test-session",
                JSONObject().put("kind", "command").put("value", "test"),
            ).get(3, TimeUnit.SECONDS)
            assertEquals("103", timetoken)
        } finally {
            client.close()
            server.shutdown()
        }
    }
    @Test fun automaticallyRestoresSessionSubscriptionAfterReconnect() {
        val server = MockWebServer()
        server.start()
        val firstSubscribed = CountDownLatch(1)
        val restored = CountDownLatch(1)
        val subscriptions = java.util.concurrent.atomic.AtomicInteger(0)

        fun response(closeAfterSubscribe: Boolean): MockResponse =
            MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                    val frame = JSONObject(text)
                    when (frame.optString("t")) {
                        "hello" -> webSocket.send(
                            JSONObject()
                                .put("t", "welcome")
                                .put("protocol", 1)
                                .put("uuid", frame.optString("uuid"))
                                .put("server", JSONObject().put("id", "test").put("name", "Test").put("version", "test"))
                                .put("timetoken", "100")
                                .put("ts", 100)
                                .put("heartbeatIntervalMs", 10_000)
                                .put("presenceGraceMs", 5_000)
                                .put("maxPayloadBytes", 65_536)
                                .toString(),
                        )
                        "sub" -> {
                            val count = subscriptions.incrementAndGet()
                            val channels = frame.getJSONArray("channels")
                            val acknowledged = JSONObject()
                            for (index in 0 until channels.length()) {
                                acknowledged.put(channels.getString(index), JSONObject().put("timetoken", "101"))
                            }
                            webSocket.send(JSONObject().put("t", "subscribed").put("id", frame.optString("id")).put("channels", acknowledged).toString())
                            if (closeAfterSubscribe && count == 1) {
                                firstSubscribed.countDown()
                                webSocket.close(1001, "simulate relay reconnect")
                            } else {
                                restored.countDown()
                            }
                        }
                    }
                }
            })

        server.enqueue(response(closeAfterSubscribe = true))
        server.enqueue(response(closeAfterSubscribe = false))
        val initialConnected = CountDownLatch(1)
        val client = HearthRelayClient(
            server.url("/").toString(),
            "bf-host-device",
            null,
            { state, _ -> if (state == "connected") initialConnected.countDown() },
        )
        try {
            client.connect()
            assertTrue(initialConnected.await(3, TimeUnit.SECONDS))
            client.subscribe("bf1.reconnect-test").get(3, TimeUnit.SECONDS)
            assertTrue(firstSubscribed.await(3, TimeUnit.SECONDS))
            assertTrue("Subscription was not restored after reconnect", restored.await(5, TimeUnit.SECONDS))
            assertEquals(2, subscriptions.get())
        } finally {
            client.close()
            server.shutdown()
        }
    }

}
