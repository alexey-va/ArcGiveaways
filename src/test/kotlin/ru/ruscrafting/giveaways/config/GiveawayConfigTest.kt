package ru.ruscrafting.giveaways.config

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.assertions.throwables.shouldThrow
import org.opentest4j.TestAbortedException
import ru.arc.config.ConfigManager
import java.nio.file.Files
import java.nio.file.Path

class GiveawayConfigTest :
    StringSpec({
        "tracked profiles use distinct server IDs and keep Lab outside live transfers" {
            val repositoryRoot = System.getProperty("ruscrafting.opsRoot")?.let(Path::of)
                ?: throw TestAbortedException("RusCrafting ops checkout is not configured")
            val live = mapOf(
                "classic" to "spawn",
                "classic_survival" to "survival",
                "parkour" to "parkour",
            )
            live.forEach { (runtime, expected) ->
                val profile = repositoryRoot.resolve("$runtime/plugins/ArcGiveaways")
                ConfigManager.clear()
                // The spawn default must not hide a missing key in the tracked profile.
                Files.isRegularFile(profile.resolve("config.yml")) shouldBe true
                ConfigManager.of(profile, "config.yml").stringOrNull("server-id") shouldBe expected
                GiveawayConfig.load(profile).also { settings ->
                    settings.serverId shouldBe expected
                    settings.allowedOrigins shouldBe live.values.toSet()
                    settings.transferOnClick shouldBe true
                    settings.hostCooldownSeconds shouldBe 0
                    settings.hostHandoffSeconds shouldBe 45
                    settings.defaultLocale shouldBe "ru"
                    settings.useClientLocale shouldBe false
                    settings.visualEffects.intensity shouldBe 1.0
                    settings.visualEffects.ambient.fireworkIntervalSeconds shouldBe 6
                    settings.visualEffects.countdown.particleCount shouldBe 320
                    settings.visualEffects.drawing.particleCount shouldBe 480
                    settings.visualEffects.winner.fireworkCount shouldBe 18
                    settings.visualEffects.glow.enabled shouldBe true
                }
            }
            ConfigManager.clear()
            val lab = repositoryRoot.resolve("scripts/lab/plugin-configs/ArcGiveaways")
            GiveawayConfig.load(lab).also { settings ->
                settings.serverId shouldBe "lab"
                settings.allowedOrigins shouldBe setOf("lab")
                settings.transferOnClick shouldBe false
                settings.importArcRedis shouldBe false
            }
            ConfigManager.clear()
        }

        "host cooldown is disabled when the setting is omitted" {
            val root = Files.createTempDirectory("arcgiveaways-default-cooldown-")
            try {
                ConfigManager.clear()
                GiveawayConfig.load(root).hostCooldownSeconds shouldBe 0
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }

        "repeated effect reads reuse one validated generation until a valid reload" {
            val root = Files.createTempDirectory("arcgiveaways-effects-generation-")
            try {
                fun candidate(scale: Double): GiveawayConfig {
                    Files.writeString(root.resolve("config.yml"),
                        "server-id: spawn\neffects:\n  item-display:\n    scale: $scale\n")
                    return GiveawayConfig.inspect(root)
                }
                val first = candidate(1.25)
                val effects = first.visualEffects
                repeat(100) { (first.visualEffects === effects) shouldBe true }
                shouldThrow<IllegalArgumentException> { candidate(4.0) }
                val updated = candidate(2.0)
                first.visualEffects.itemDisplay.scale shouldBe 1.25
                updated.visualEffects.itemDisplay.scale shouldBe 2.0
                (updated.visualEffects === effects) shouldBe false
            } finally {
                root.toFile().deleteRecursively()
            }
        }

        "cached origins and firework palettes cannot be mutated through their public views" {
            val root = Files.createTempDirectory("arcgiveaways-readonly-settings-")
            try {
                Files.writeString(
                    root.resolve("config.yml"),
                    """
                    server-id: spawn
                    cross-server:
                      allowed-origins: [Parkour, spawn, parkour, survival]
                    effects:
                      firework-style:
                        colors: ['#ff0000', '#0000ff', '#ff0000']
                        fade-colors: ['#ccddff', '#112233']
                    """.trimIndent(),
                )
                val settings = GiveawayConfig.inspect(root)
                val style = settings.visualEffects.fireworkStyle
                shouldThrow<UnsupportedOperationException> { (settings.allowedOrigins as MutableSet).clear() }
                shouldThrow<UnsupportedOperationException> { (style.colors as MutableList)[0] = "#000000" }
                shouldThrow<UnsupportedOperationException> { (style.fadeColors as MutableList).clear() }
                settings.allowedOrigins.toList() shouldBe listOf("parkour", "spawn", "survival")
                style.colors shouldBe listOf("#ff0000", "#0000ff", "#ff0000")
                style.fadeColors shouldBe listOf("#ccddff", "#112233")
            } finally {
                root.toFile().deleteRecursively()
            }
        }

        "visual spectacle defaults are vivid but bounded" {
            val root = Files.createTempDirectory("arcgiveaways-default-effects-")
            try {
                ConfigManager.clear()
                val effects = GiveawayConfig.load(root).visualEffects

                effects.countdownThresholdSeconds shouldBe 5
                effects.intensity shouldBe 1.0
                effects.ambient.particleCount shouldBe 160
                effects.ambient.fireworkIntervalSeconds shouldBe 6
                effects.drawing.particleCount shouldBe 480
                effects.winner.particleCount shouldBe 1000
                effects.winner.fireworkCount shouldBe 18
                effects.fireworkStyle.colors.size shouldBe 6
                effects.glow shouldBe GiveawayGlowSettings(enabled = true, host = true, participants = true)
                effects.itemDisplay shouldBe GiveawayItemDisplaySettings(
                    enabled = true,
                    heightAboveHead = 0.65,
                    scale = 1.25,
                    rotationPeriodTicks = 80,
                )
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }

        "visual spectacle rejects unsafe particle counts" {
            val root = Files.createTempDirectory("arcgiveaways-invalid-effects-")
            try {
                Files.writeString(
                    root.resolve("config.yml"),
                    """
                    server-id: spawn
                    effects:
                      scenes:
                        ambient:
                          particle-count: 601
                    """.trimIndent(),
                )
                ConfigManager.clear()

                shouldThrow<IllegalArgumentException> { GiveawayConfig.load(root) }
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }

        "item display rejects unsafe transforms and rotation periods" {
            val root = Files.createTempDirectory("arcgiveaways-invalid-item-display-")
            try {
                listOf(
                    "height-above-head: -0.01",
                    "scale: 3.01",
                    "rotation-period-ticks: 19",
                ).forEach { invalidSetting ->
                    Files.writeString(
                        root.resolve("config.yml"),
                        """
                        server-id: spawn
                        effects:
                          item-display:
                            $invalidSetting
                        """.trimIndent(),
                    )
                    ConfigManager.clear()

                    shouldThrow<IllegalArgumentException> { GiveawayConfig.load(root) }
                }
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }

        "Redis bootstrap heals a persisted node identity without changing its connection" {
            val root = Files.createTempDirectory("arcgiveaways-redis-identity-")
            try {
                Files.writeString(
                    root.resolve("config.yml"),
                    """
                    server-id: survival
                    redis:
                      import-arc-credentials: false
                    """.trimIndent(),
                )
                Files.createDirectories(root.resolve("modules"))
                Files.writeString(
                    root.resolve("modules/redis.yml"),
                    """
                    enabled: true
                    host: 127.0.0.1
                    port: 16379
                    username: fixture
                    password: fixture-secret
                    server-name: spawn
                    main-server: true
                    """.trimIndent(),
                )

                ConfigManager.clear()
                val settings = GiveawayConfig.load(root)
                val redis = GiveawayRedisBootstrap.load(root, settings)

                redis.serverName shouldBe "survival"
                redis.mainServer shouldBe false
                redis.host shouldBe "127.0.0.1"
                redis.port shouldBe 16379
                redis.username shouldBe "fixture"
                redis.password shouldBe "fixture-secret"
            } finally {
                ConfigManager.clear()
                root.toFile().deleteRecursively()
            }
        }
    })
