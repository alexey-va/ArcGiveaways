package ru.ruscrafting.giveaways.network

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import ru.arc.network.BackendServerId
import ru.arc.redis.RedisConnection
import ru.arc.redis.RedisManager
import ru.arc.redis.ServerIdentity
import ru.arc.testing.containers.RedisTestService
import java.util.UUID
import java.util.concurrent.CompletableFuture

class RedisManagerIntegrationTest :
    StringSpec({
        "two backends dispatch one routed giveaway ticket and only its current recipient can claim it" {
            RedisTestService.start().use { service ->
                val connection = RedisConnection(service.endpoint.host, service.endpoint.port)
                RedisManager(connection, ServerIdentity { "spawn" }).use { sender ->
                    RedisManager(connection, ServerIdentity { "survival" }).use { receiver ->
                        val origin = RedisGiveawayRepository(sender)
                        val host = RedisGiveawayRepository(receiver)
                        val destination = BackendServerId.of("survival")
                        val allowed = setOf("spawn", destination.value)
                        val player = UUID.randomUUID()
                        val id = UUID.randomUUID().toString()
                        val now = System.currentTimeMillis()
                        host.advertiseArrivalTickets(destination.value, now + 60_000).join()
                        origin.sendPendingJoin(player, id, "spawn", destination, now, now + 30_000) {
                            CompletableFuture.completedFuture(true)
                        }.join() shouldBe true
                        origin.consumePendingJoin(player, BackendServerId.of("spawn"), allowed, { now }) { error("Wrong backend") }.join() shouldBe null
                        val arrivals = List(8) {
                            host.consumePendingJoin(player, destination, allowed, { now }) { CompletableFuture.completedFuture(true) }
                        }
                        arrivals.mapNotNull { it.join()?.giveawayId } shouldBe listOf(id)
                    }
                }
            }
        }

        "Lua compare-and-set is atomic against a disposable Redis server" {
            RedisTestService.start().use { service ->
                var redis: RedisManager? = null
                try {
                    redis = RedisManager(
                        RedisConnection(service.endpoint.host, service.endpoint.port),
                        ServerIdentity { "integration" },
                    )
                    val connected = requireNotNull(redis) { "Disposable Redis did not become ready" }

                    val attempts = (1..32).map { value ->
                        CompletableFuture.supplyAsync {
                            connected.compareAndSetMapEntry("giveaways", "shared", null, value.toString()).join()
                        }
                    }
                    CompletableFuture.allOf(*attempts.toTypedArray()).join()
                    attempts.count { it.join() }.shouldBe(1)
                    connected.compareAndSetMapEntry("giveaways", "shared", "stale", null).join().shouldBeFalse()
                    val current = connected.loadMapEntries("giveaways", "shared").join().single()
                    connected.compareAndSetMapEntry("giveaways", "shared", current, null).join().shouldBeTrue()
                    connected.loadMapEntries("giveaways", "shared").join().single() shouldBe null
                } finally {
                    redis?.close()
                }
            }
        }
    })
