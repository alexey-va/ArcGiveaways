package ru.ruscrafting.giveaways.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import ru.ruscrafting.giveaways.giveaway
import ru.ruscrafting.giveaways.participant

class GiveawayEngineTest :
    StringSpec({
        val engine = GiveawayEngine(maxParticipants = 3, minimumParticipants = 2) { bound -> bound - 1 }

        "join is unique, bounded, and excludes the host" {
            val initial = giveaway()
            val first = participant("First")
            val joined = (engine.join(initial, first) as JoinDecision.Joined).record

            engine.join(joined, first) shouldBe JoinDecision.AlreadyJoined(joined)
            engine.join(joined, GiveawayParticipant(initial.hostId, "Host", 2_000)) shouldBe JoinDecision.HostExcluded

            val full = (engine.join((engine.join(joined, participant("Second")) as JoinDecision.Joined).record, participant("Third")) as JoinDecision.Joined).record
            engine.join(full, participant("Fourth")) shouldBe JoinDecision.Full
        }

        "draw snapshots only eligible registered participants and selects once" {
            val first = participant("First")
            val second = participant("Second")
            val outsider = participant("Outsider")
            val open = giveaway(participants = listOf(first, second))

            val drawing = engine.beginDraw(open, listOf(first, second, outsider, first), nowMs = 50_000, drawingMillis = 6_000)
            drawing.status shouldBe GiveawayStatus.DRAWING
            drawing.drawingCandidates shouldBe listOf(first, second)

            val selected = engine.selectWinner(drawing)
            selected.status shouldBe GiveawayStatus.AWAITING_DELIVERY
            selected.winner shouldBe second
            shouldThrow<IllegalArgumentException> { engine.selectWinner(selected) }
        }

        "insufficient nearby participants moves the item into refund recovery" {
            val first = participant("First")
            val result = engine.beginDraw(giveaway(participants = listOf(first)), listOf(first), 50_000, 6_000)

            result.status shouldBe GiveawayStatus.AWAITING_REFUND
            result.terminalReason shouldBe "not_enough_participants"
        }

        "host reservation ends when only delivery or refund recovery remains" {
            giveaway(GiveawayStatus.PREPARING).reservesHost() shouldBe true
            giveaway(GiveawayStatus.OPEN).reservesHost() shouldBe true
            giveaway(GiveawayStatus.DRAWING).reservesHost() shouldBe true
            giveaway(GiveawayStatus.AWAITING_REFUND).reservesHost() shouldBe false
            giveaway(GiveawayStatus.CANCELLED).reservesHost() shouldBe false
        }

        "cancelling a handoff clears its transient timing" {
            val handingOff = giveaway().copy(
                hostHandoffStartedAtMs = 10_000,
                hostHandoffUntilMs = 55_000,
            ).validated()

            val cancelled = engine.cancel(handingOff, 55_000, "host_handoff_timeout").validated()

            cancelled.status shouldBe GiveawayStatus.AWAITING_REFUND
            cancelled.hostHandoffStartedAtMs shouldBe null
            cancelled.hostHandoffUntilMs shouldBe null
            shouldThrow<IllegalArgumentException> {
                cancelled.copy(hostHandoffStartedAtMs = 10_000, hostHandoffUntilMs = 55_000).validated()
            }
        }

        "a full draw keeps the first eligible occurrence and rejects invalid snapshots" {
            val players = List(250) { participant("Player$it") }
            val record = giveaway(participants = players)
            val full = GiveawayEngine(250, 1) { 0 }
            val outsider = participant("Outsider")
            val candidates = players.reversed()
            val draw = full.beginDraw(record, candidates + outsider + candidates.first().copy(playerName = "Later"), 50_000, 6_000)
            draw.validated().drawingCandidates shouldBe candidates
            full.selectWinner(draw).validated().winner shouldBe players.last()
            shouldThrow<IllegalArgumentException> { draw.copy(participants = players.drop(1) + players.last()).validated() }
            shouldThrow<IllegalArgumentException> { draw.copy(drawingCandidates = candidates.drop(1) + candidates.last()).validated() }
            shouldThrow<IllegalArgumentException> { draw.copy(drawingCandidates = candidates.drop(1) + outsider).validated() }
            shouldThrow<IllegalArgumentException> { draw.copy(winner = outsider).validated() }
        }

        "item digest matches the original format and decoder output is not shared" {
            val raw = byteArrayOf(1, 2, 3)
            val payload = ItemPayload.capture("minecraft:diamond", 1, raw)
            payload.sha256 shouldBe "039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81"
            raw[0] = 4
            payload.decodedBytes()[1] = 5
            payload.nativeBytes().toList() shouldBe listOf<Byte>(1, 2, 3)
            shouldThrow<IllegalArgumentException> { payload.copy(sha256 = payload.sha256.uppercase()).decodedBytes() }
        }

        "item payload rejects corruption" {
            val payload = ItemPayload.capture("minecraft:diamond", 1, byteArrayOf(1, 2, 3))
            shouldThrow<IllegalArgumentException> { payload.copy(bytesBase64 = "AQIE").decodedBytes() }
        }
    })
