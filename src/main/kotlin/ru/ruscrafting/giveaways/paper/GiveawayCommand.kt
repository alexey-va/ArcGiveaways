package ru.ruscrafting.giveaways.paper

import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture
import ru.ruscrafting.giveaways.config.GiveawayLocale
import ru.ruscrafting.giveaways.config.MessageKey

class GiveawayCommand(
    private val service: GiveawayService,
    private val locale: GiveawayLocale,
    private val reload: () -> CompletableFuture<Result<Unit>>,
    private val redisConnected: () -> Boolean,
    private val openMenu: (Player) -> Unit = {},
    private val qaReport: (CommandSender, String?) -> CompletableFuture<Unit> = service::sendQaReport,
) : CommandExecutor, TabCompleter {
    override fun onCommand(sender: CommandSender, command: Command, label: String, args: Array<out String>): Boolean {
        if (args.isEmpty()) {
            (sender as? Player)?.let(openMenu) ?: sender.sendMessage(locale.render(MessageKey.HELP, sender))
            return true
        }
        val subcommand = args[0].lowercase()
        if (args.getOrNull(1).equals("debug", ignoreCase = true)) return true
        if (subcommand == "debug") {
            if (sender.isLocalConsole() && args.size == 1) sender.sendMessage(service.debugSnapshot(redisConnected()))
            return true
        }
        if (subcommand == "admin") {
            if (!sender.canViewAdmin() || args.size != 1) return true
            val count = service.currentGiveawayCount(redisConnected())
            if (count == null) sender.sendMessage(locale.render(MessageKey.ADMIN_UNAVAILABLE, sender))
            else sender.sendMessage(locale.render(MessageKey.ADMIN_OVERVIEW, sender, mapOf(
                "count" to locale.text(count), "seconds" to locale.text(service.menuOpenSeconds()),
            )))
            if (sender.hasPermission(ADMIN_PERMISSION)) sender.sendMessage(locale.render(MessageKey.ADMIN_ACTIONS, sender))
            return true
        }
        if (subcommand == "help") {
            sender.sendMessage(locale.render(MessageKey.HELP, sender))
            if (sender.canViewAdmin()) sender.sendMessage(locale.render(MessageKey.ADMIN_HINT, sender))
            return true
        }
        if (subcommand == "menu") {
            (sender as? Player)?.let(openMenu) ?: sender.sendMessage(locale.render(MessageKey.PLAYER_ONLY, sender))
            return true
        }
        if (subcommand == "reload" || subcommand == "qa") {
            if (!sender.hasPermission(ADMIN_PERMISSION)) {
                sender.sendMessage(locale.render(MessageKey.NO_PERMISSION, sender))
                return true
            }
            if (subcommand == "qa") {
                qaReport(sender, args.getOrNull(1))
            } else {
                reload().thenAccept { result -> result.fold(
                    onSuccess = { sender.sendMessage(locale.render(MessageKey.RELOAD_OK, sender)) },
                    onFailure = { sender.sendMessage(locale.render(MessageKey.RELOAD_FAILED, sender, mapOf("reason" to locale.text(it.message ?: "unknown")))) },
                ) }
            }
            return true
        }
        val player = sender as? Player
        if (player == null) {
            sender.sendMessage(locale.render(MessageKey.PLAYER_ONLY, sender))
            return true
        }
        if (!player.hasPermission("arcgiveaways.use")) {
            player.sendMessage(locale.render(MessageKey.NO_PERMISSION, player))
            return true
        }
        when (subcommand) {
            "start" -> {
                if (!player.hasPermission("arcgiveaways.start")) player.sendMessage(locale.render(MessageKey.NO_PERMISSION, player))
                else {
                    val rawAmount = args.getOrNull(1)
                    val amount = rawAmount?.toIntOrNull()
                    if (rawAmount != null && amount == null) player.sendMessage(locale.render(MessageKey.HELP, player))
                    else service.startGiveaway(player, amount)
                }
            }
            "join" -> args.getOrNull(1)?.let { service.join(player, it) }
                ?: player.sendMessage(locale.render(MessageKey.HELP, player))
            "follow", "tp" -> args.getOrNull(1)?.let { service.follow(player, it) }
                ?: player.sendMessage(locale.render(MessageKey.HELP, player))
            "status", "list" -> service.sendStatus(player)
            "cancel" -> service.cancel(player, args.getOrNull(1))
            "claim" -> service.claim(player)
            else -> player.sendMessage(locale.render(MessageKey.HELP, player))
        }
        return true
    }

    override fun onTabComplete(sender: CommandSender, command: Command, alias: String, args: Array<out String>): List<String> {
        val canParticipate = sender is Player && sender.hasPermission("arcgiveaways.use")
        if (args.size == 1) {
            val available = buildList {
                if (sender is Player) add("menu")
                add("help")
                if (canParticipate) {
                    if (sender.hasPermission("arcgiveaways.start")) add("start")
                    addAll(listOf("join", "follow", "status", "cancel", "claim"))
                }
                if (sender.canViewAdmin()) add("admin")
                if (sender.isLocalConsole()) add("debug")
                if (sender.hasPermission(ADMIN_PERMISSION)) addAll(listOf("reload", "qa"))
            }
            return available.filter { it.startsWith(args[0], ignoreCase = true) }
        }
        if (args.size == 2 && canParticipate && args[0].equals("join", true)) {
            return service.activeRecords().map { it.displayId() }.filter { it.startsWith(args[1], true) }
        }
        if (args.size == 2 && canParticipate && (args[0].equals("follow", true) || args[0].equals("tp", true))) {
            return service.activeRecords().map { it.displayId() }.filter { it.startsWith(args[1], true) }
        }
        if (args.size == 2 && args[0].equals("qa", true) && sender.hasPermission(ADMIN_PERMISSION)) {
            return service.activeRecords().map { it.displayId() }.filter { it.startsWith(args[1], true) }
        }
        return emptyList()
    }

    private fun CommandSender.isLocalConsole() = this is ConsoleCommandSender && this !is RemoteConsoleCommandSender

    private fun CommandSender.canViewAdmin() = isLocalConsole() ||
        this is Player && isOnline && hasPermission(ADMIN_PERMISSION)

    private companion object {
        const val ADMIN_PERMISSION = "arcgiveaways.admin"
    }
}
