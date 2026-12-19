package ru.ruscrafting.giveaways.paper

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import net.kyori.adventure.text.Component
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.BlockCommandSender
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import ru.ruscrafting.giveaways.config.GiveawayConfig
import java.nio.file.Files
import org.bukkit.entity.Player
import ru.ruscrafting.giveaways.config.GiveawayLocale
import ru.ruscrafting.giveaways.domain.GiveawayRecord

class GiveawayCommandTest : StringSpec({
    "admin and console-only snapshots share the alias gate and never launch a QA report" {
        val root = Files.createTempDirectory("giveaway-admin")
        val settings = GiveawayConfig.inspect(root)
        val locale = GiveawayLocale(root) { settings }
        val service = mockk<GiveawayService>()
        every { service.currentGiveawayCount(true) } returns 2
        every { service.currentGiveawayCount(false) } returns null
        every { service.menuOpenSeconds() } returns 45
        every { service.debugSnapshot(true) } returns "ARCGIVEAWAYS_DEBUG active=2"
        var connected = true
        var reads = 0
        val handler = GiveawayCommand(service, locale, { error("unexpected reload") },
            redisConnected = { reads++; connected }, qaReport = { _, _ -> error("unexpected QA") })
        val command = mockk<Command>()
        val op = mockk<Player>(relaxed = true)
        val user = mockk<Player>(relaxed = true)
        val offline = mockk<Player>(relaxed = true)
        val console = mockk<ConsoleCommandSender>(relaxed = true)
        val remote = mockk<RemoteConsoleCommandSender>(relaxed = true)
        val block = mockk<BlockCommandSender>(relaxed = true)
        every { op.isOp } returns true
        every { op.isOnline } returns true
        every { user.isOnline } returns true
        for (sender in listOf(op, offline, remote, block, console)) {
            every { sender.hasPermission(any<String>()) } returns true
        }
        for (sender in listOf(op, user, offline, console, remote, block)) {
            val messages = mutableListOf<String>()
            every { sender.sendMessage(any<Component>()) } answers {
                messages += PlainTextComponentSerializer.plainText().serialize(firstArg())
            }
            every { sender.sendMessage(any<String>()) } answers { messages += firstArg<String>() }
            for (alias in listOf("giveaway", "giveaways", "razdacha")) {
                fun complete(vararg args: String) = handler.onTabComplete(sender, command, alias, args)
                fun execute(vararg args: String) = handler.onCommand(sender, command, alias, args)
                val admin = sender === op || sender === console
                val before = reads
                complete("").contains("admin") shouldBe admin
                complete("De") shouldBe if (sender === console) listOf("debug") else emptyList()
                complete("debug", "") shouldBe emptyList()
                complete("admin", "de") shouldBe emptyList()
                messages.clear()
                execute("DeBuG", "reload") shouldBe true
                execute("admin", "debug") shouldBe true
                execute("help", "debug") shouldBe true
                execute("qa", "debug") shouldBe true
                execute("reload", "debug") shouldBe true
                execute("DeBuG") shouldBe true
                messages shouldBe if (sender === console) listOf("ARCGIVEAWAYS_DEBUG active=2") else emptyList()
                messages.clear()
                execute("AdMiN") shouldBe true
                if (admin) {
                    messages.first() shouldBe "Раздача • Активных раздач — 2. Сбор — 45 сек."
                    messages.last().contains("/giveaway reload") shouldBe true
                    connected = false
                    messages.clear()
                    execute("admin") shouldBe true
                    messages.first() shouldBe "Раздача • Нет свежих данных о раздачах."
                    connected = true
                } else {
                    reads shouldBe before
                    messages shouldBe emptyList()
                }
                messages.clear()
                execute("help") shouldBe true
                messages.none { "debug" in it } shouldBe true
                messages.any { "/giveaway admin" in it } shouldBe admin
            }
        }
        verify(exactly = 3) { service.debugSnapshot(true) }
    }

    "completion respects participation start and admin permissions without player fallback" {
        val record = mockk<GiveawayRecord> { every { displayId() } returns "ab12cd34" }
        val service = mockk<GiveawayService> { every { activeRecords() } returns listOf(record) }
        val handler = GiveawayCommand(service, mockk(), { java.util.concurrent.CompletableFuture.completedFuture(Result.success(Unit)) }, { true })
        val command = mockk<Command>()
        val player = mockk<Player>(relaxed = true)
        every { player.hasPermission("arcgiveaways.use") } returns true

        handler.onTabComplete(player, command, "giveaway", arrayOf("st")) shouldBe listOf("status")
        every { player.hasPermission("arcgiveaways.start") } returns true
        handler.onTabComplete(player, command, "giveaway", arrayOf("ST")) shouldBe listOf("start", "status")
        handler.onTabComplete(player, command, "giveaway", arrayOf("JoIn", "AB")) shouldBe listOf("ab12cd34")
        listOf(arrayOf("start", ""), arrayOf("status", ""), arrayOf("join", "ab12cd34", ""), arrayOf("unknown", ""), arrayOf("qa", "")).forEach {
            handler.onTabComplete(player, command, "giveaway", it) shouldBe emptyList()
        }
        every { player.hasPermission("arcgiveaways.use") } returns false
        handler.onTabComplete(player, command, "giveaway", arrayOf("")) shouldBe listOf("menu", "help")
        handler.onTabComplete(player, command, "giveaway", arrayOf("join", "")) shouldBe emptyList()
        val console = mockk<CommandSender>(relaxed = true)
        every { console.hasPermission("arcgiveaways.admin") } returns true
        handler.onTabComplete(console, command, "giveaway", arrayOf("")) shouldBe listOf("help", "reload", "qa")
        handler.onTabComplete(console, command, "giveaway", arrayOf("qa", "ab")) shouldBe listOf("ab12cd34")
    }

    "qa is console-safe and returns stable machine-readable lines" {
        val service = mockk<GiveawayService>()
        val locale = mockk<GiveawayLocale>()
        val sender = mockk<CommandSender>(relaxed = true)
        val command = mockk<Command>()
        every { sender.hasPermission("arcgiveaways.admin") } returns true
        val report = listOf(
            "ARCGIVEAWAYS_QA status=ok server=survival records=1 active=1 journals=2",
            "ARCGIVEAWAYS_QA_JOURNAL id=bd624545 kind=REFUND status=PREPARED player=ONLINE state=AFTER changes=1",
        )

        val handled = GiveawayCommand(service, locale, { java.util.concurrent.CompletableFuture.completedFuture(Result.success(Unit)) }, { true }) { target, query ->
            if (query == "bd624545") report.forEach(target::sendMessage)
            java.util.concurrent.CompletableFuture.completedFuture(Unit)
        }
            .onCommand(sender, command, "giveaway", arrayOf("qa", "bd624545"))

        handled shouldBe true
        verify(exactly = 1) { sender.sendMessage("ARCGIVEAWAYS_QA status=ok server=survival records=1 active=1 journals=2") }
        verify(exactly = 1) { sender.sendMessage("ARCGIVEAWAYS_QA_JOURNAL id=bd624545 kind=REFUND status=PREPARED player=ONLINE state=AFTER changes=1") }
    }

    "root and menu open the native menu while help stays textual" {
        val service = mockk<GiveawayService>(relaxed = true)
        val locale = mockk<GiveawayLocale>(relaxed = true)
        val player = mockk<Player>(relaxed = true)
        val command = mockk<Command>()
        var opened = 0
        val handler = GiveawayCommand(
            service,
            locale,
            { java.util.concurrent.CompletableFuture.completedFuture(Result.success(Unit)) },
            redisConnected = { true },
            openMenu = { opened += 1 },
        )

        handler.onCommand(player, command, "giveaway", emptyArray()) shouldBe true
        handler.onCommand(player, command, "giveaway", arrayOf("menu")) shouldBe true
        handler.onCommand(player, command, "giveaway", arrayOf("help")) shouldBe true

        opened shouldBe 2
        verify(exactly = 1) { player.sendMessage(any<Component>()) }
    }
})
