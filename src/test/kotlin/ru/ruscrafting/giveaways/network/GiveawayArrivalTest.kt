package ru.ruscrafting.giveaways.network

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import ru.arc.network.BackendServerId
import ru.arc.redis.InMemoryRedis
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.redis.safety.RedisHashConsumeResult
import ru.arc.redis.safety.RedisHashUpdater
import ru.ruscrafting.giveaways.giveaway
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.TimeUnit

class GiveawayArrivalTest : StringSpec({
    val key = RedisGiveawayRepository.PENDING_KEY
    val player = UUID(0, 7)
    val origin = BackendServerId.of("survival")
    val host = BackendServerId.of("spawn")
    val allowed = setOf(origin.value, host.value)
    val now = 1_000L
    val deadline = now + 5_000

    "an old writer's pending join survives another backend, a retired connection and a racing replacement" {
        val redis = InMemoryRedis()
        val repository = RedisGiveawayRepository(redis)
        val first = giveaway()
        val next = giveaway()
        listOf(first, next).forEach { repository.create(it).join() shouldBe true }
        val old = Gson().toJson(LegacyJoin(first.id, deadline))
        val replacement = Gson().toJson(LegacyJoin(next.id, deadline))
        redis.saveMapEntries(key, player.toString(), old).join()
        repository.consumePendingJoin(player, origin, allowed, { now }) { error("Wrong backend") }.join() shouldBe null
        repository.consumePendingJoin(player, host, allowed, { now }) { CompletableFuture.completedFuture(false) }.join() shouldBe null
        redis.loadMapEntries(key, player.toString()).join().single() shouldBe old
        repository.consumePendingJoin(player, host, allowed, { now }) {
            redis.saveMapEntries(key, player.toString(), replacement).thenApply { true }
        }.join() shouldBe null
        repository.consumePendingJoin(player, host, allowed, { now }) { CompletableFuture.completedFuture(true) }.join()?.giveawayId shouldBe next.id
        repository.consumePendingJoin(player, host, allowed, { now }) { error("Already claimed") }.join() shouldBe null
    }

    "an old receiver accepts the only row written for an unadvertised or expired backend" {
        val redis = InMemoryRedis()
        val repository = RedisGiveawayRepository(redis)
        val id = giveaway().id
        val legacy = RedisHashUpdater(redis, key, BoundedJsonCodec(
            Gson(), LegacyJoin::class.java, JsonObjectContract(setOf("giveawayId", "expiresAtMs")),
            JsonResourceBounds(512), { require(UUID.fromString(it.giveawayId).toString() == it.giveawayId && it.expiresAtMs > 0) },
        ))
        for (marker in listOf(null, now)) {
            if (marker != null) repository.advertiseArrivalTickets(host.value, marker).join()
            repository.sendPendingJoin(player, id, origin.value, host, now, deadline) { CompletableFuture.completedFuture(true) }.join() shouldBe true
            (legacy.consume(player.toString()).join() as RedisHashConsumeResult.Consumed<LegacyJoin>).value shouldBe LegacyJoin(id, deadline)
            repository.consumePendingJoin(player, host, allowed, { now }) { error("No second actionable row") }.join() shouldBe null
        }
    }

    "new attempts in the same millisecond have distinct nonces and late send failures cannot revoke a replacement" {
        val redis = InMemoryRedis()
        val repository = RedisGiveawayRepository(redis)
        val id = giveaway().id
        repository.advertiseArrivalTickets(host.value, now + 60_000).join()
        val issued = CompletableFuture<String>()
        val result = CompletableFuture<Boolean>()
        val first = repository.sendPendingJoin(player, id, origin.value, host, now, deadline) { issued.complete(it.encoded); result }
        val old = issued.get(5, TimeUnit.SECONDS)
        repository.sendPendingJoin(player, id, origin.value, host, now, deadline) { CompletableFuture.completedFuture(true) }.join() shouldBe true
        val next = requireNotNull(redis.loadMapEntries(key, player.toString()).join().single())
        val oldNonce = JsonParser.parseString(old).asJsonObject.getAsJsonObject("route")["nonce"]
        val nextNonce = JsonParser.parseString(next).asJsonObject.getAsJsonObject("route")["nonce"]
        (oldNonce == nextNonce) shouldBe false
        result.complete(false)
        first.join() shouldBe false
        repository.consumePendingJoin(player, origin, allowed, { now }) { error("Wrong backend") }.join() shouldBe null
        repository.consumePendingJoin(player, host, setOf(host.value), { now }) { error("Untrusted origin") }.join() shouldBe null
        val copiedPlayer = UUID(0, 8)
        redis.saveMapEntries(key, copiedPlayer.toString(), next).join()
        repository.consumePendingJoin(copiedPlayer, host, allowed, { now }) { error("Wrong player") }.join() shouldBe null
        repository.consumePendingJoin(player, host, allowed, { now }) { CompletableFuture.completedFuture(true) }.join()?.route?.nonce shouldBe nextNonce.asString

        repository.sendPendingJoin(player, id, origin.value, host, now, deadline) { CompletableFuture.completedFuture(false) }.join() shouldBe false
        redis.loadMapEntries(key, player.toString()).join().single() shouldBe null
        val broken = JsonParser.parseString(next).asJsonObject.apply { getAsJsonObject("route").remove("nonce") }.toString()
        redis.saveMapEntries(key, player.toString(), broken).join()
        shouldThrow<CompletionException> {
            repository.consumePendingJoin(player, host, allowed, { now }) { error("Malformed route") }.join()
        }
        redis.loadMapEntries(key, player.toString()).join().single() shouldBe broken
    }

    "a failed fallback send leaves an indistinguishable legacy replacement until its deadline" {
        val redis = InMemoryRedis()
        val repository = RedisGiveawayRepository(redis)
        val record = giveaway()
        repository.create(record).join()
        val same = Gson().toJson(LegacyJoin(record.id, deadline))
        repository.sendPendingJoin(player, record.id, origin.value, host, now, deadline) {
            redis.saveMapEntries(key, player.toString(), same).thenApply { false }
        }.join() shouldBe false
        redis.loadMapEntries(key, player.toString()).join().single() shouldBe same
        repository.consumePendingJoin(player, host, allowed, { deadline + 1 }) { CompletableFuture.completedFuture(true) }.join() shouldBe null
        redis.loadMapEntries(key, player.toString()).join().single() shouldBe null
    }
})

private data class LegacyJoin(val giveawayId: String, val expiresAtMs: Long)
