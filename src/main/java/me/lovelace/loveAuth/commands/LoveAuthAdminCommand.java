package me.lovelace.loveAuth.commands;

import me.lovelace.loveAuth.LoveAuth;
import me.lovelace.loveAuth.database.DatabaseManager;
import me.lovelace.loveAuth.lang.LangManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Единая административная команда плагина: {@code /loveauthadmin <subcommand>}. */
public final class LoveAuthAdminCommand implements CommandExecutor, TabCompleter {
    private final LoveAuth plugin;

    public LoveAuthAdminCommand(LoveAuth plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("loveauth.admin")) {
            return true;
        }

        handleCommand(sender, args);
        return true;
    }

    public void handleCommand(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return;
        }

        LangManager lang = plugin.getLangManager();
        String sub = args[0].toLowerCase();
        switch (sub) {
            case "visibility" -> visibility(sender, args);
            case "help", "помощь" -> sendHelp(sender);
            case "reload", "перезагрузка" -> {
                // loveauth.reload объявлен в plugin.yml (и как child loveauth.admin), но нигде
                // не проверялся: перезагрузка гейтилась только общим loveauth.admin, из-за чего
                // выдать право исключительно на reload было невозможно.
                if (!sender.hasPermission("loveauth.reload")) {
                    return;
                }
                plugin.getConfigManager().reload();
                plugin.getLangManager().load();
                plugin.getQueueManager().stop();
                plugin.getQueueManager().start();
                plugin.getLimboManager().initialize();
                if (plugin.getDiscordAuthManager() != null) {
                    plugin.getDiscordAuthManager().shutdown();
                    plugin.getDiscordAuthManager().initialize();
                }
                lang.send(sender, "general.reloaded");
            }
            case "unlock", "разблокировать" -> {
                if (args.length < 2) { sendUsage(sender, "/loveauthadmin unlock <игрок>"); return; }
                String target = args[1];
                plugin.getDatabaseManager().findPlayerByName(target).thenAccept(record -> {
                    if (record.isEmpty()) lang.send(sender, "general.player-not-found", Map.of("player", target));
                    else plugin.getBruteForceProtection().unlockAccount(record.get().uuid()).thenRun(() -> lang.send(sender, "commands.admin-unlock", Map.of("player", target)));
                });
            }
            case "unblockip", "разблокироватьайпи" -> {
                if (args.length < 2) { sendUsage(sender, "/loveauthadmin unblockip <ip>"); return; }
                String partialIp = args[1];
                plugin.getDatabaseManager().getRawIpFromBlocked(partialIp).thenAccept(optIp -> {
                    if (optIp.isEmpty()) lang.send(sender, "commands.ip-not-found");
                    else plugin.getDatabaseManager().clearIpBlock(optIp.get()).thenRun(() -> lang.send(sender, "commands.ip-unblocked", Map.of("ip", optIp.get())));
                });
            }
            case "session", "сессия" -> {
                if (args.length < 3) { sendUsage(sender, "/loveauthadmin session reset <игрок>"); return; }
                if (args[1].equalsIgnoreCase("reset") || args[1].equalsIgnoreCase("сброс")) {
                    String target = args[2];
                    plugin.getDatabaseManager().findPlayerByName(target).thenAccept(record -> {
                        if (record.isEmpty()) lang.send(sender, "general.player-not-found", Map.of("player", target));
                        else plugin.getSessionManager().invalidate(record.get().uuid())
                            .thenRun(() -> {
                                lang.send(sender, "commands.session-reset-for", Map.of("player", target));
                                Player p = Bukkit.getPlayer(record.get().uuid());
                                if (p != null) Bukkit.getScheduler().runTask(plugin, () -> p.kick(lang.component("commands.session-reset")));
                            });
                    });
                }
            }
            case "info", "инфо" -> {
                if (args.length < 2) { sendUsage(sender, "/loveauthadmin info <игрок>"); return; }
                String target = args[1];
                plugin.getDatabaseManager().findPlayerByName(target).thenAccept(record -> {
                    if (record.isEmpty()) lang.send(sender, "general.player-not-found", Map.of("player", target));
                    else {
                        DatabaseManager.PlayerRecord pr = record.get();
                        plugin.getDatabaseManager().getAlts(pr.lastIp()).thenAccept(alts -> {
                            lang.send(sender, "commands.admin-info-header", Map.of("player", pr.username()));
                            sender.sendMessage("§8» §7UUID: §f" + pr.uuid());
                            sender.sendMessage("§8» §7IP: §f" + (pr.lastIp() != null ? pr.lastIp() : "---"));
                            sender.sendMessage("§8» §7Discord: §f" + (pr.hasDiscord() ? "Linked" : "No"));
                            sender.sendMessage("§8» §7Alts: §f" + String.join(", ", alts));
                        });
                    }
                });
            }
            case "delete", "удалить" -> {
                if (args.length < 2) { sendUsage(sender, "/loveauthadmin delete <игрок>"); return; }
                doDeletePlayer(sender, args[1]);
            }
            case "resetpassword", "сбросить-пароль" -> {
                if (args.length < 2) { sendUsage(sender, "/loveauthadmin resetpassword <игрок>"); return; }
                doResetPassword(sender, args[1]);
            }
            case "setfirstspawn", "установитьпервыйспавн" -> {
                if (!(sender instanceof Player player)) {
                    lang.send(sender, "general.player-only");
                    return;
                }
                plugin.getConfigManager().setRegisterSpawnLocation(player.getLocation());
                lang.send(sender, "commands.admin-setfirstspawn-success");
            }
            case "amnesty", "амнистия" -> {
                plugin.getDatabaseManager().clearAllIpBlocks()
                    .thenCompose(unused -> plugin.getDatabaseManager().unlockAllAccounts())
                    .thenRun(() -> {
                        lang.send(sender, "commands.amnesty-done", Map.of("sender", sender.getName()));
                        plugin.getLogManager().database(
                            sender instanceof Player p ? p.getUniqueId() : null,
                            "AMNESTY",
                            "By " + sender.getName(),
                            null
                        );
                    });
            }
            default -> sendHelp(sender);
        }
    }

    /**
     * Forgotten password without losing the account: the hash is wiped and the Discord link stays, so the owner
     * logs in through Discord and sets a new password in /loveauth account. Refused without Discord: such an
     * account would then have no way back in (register() rejects an existing row), and anyone typing the
     * nickname could not be told apart from the owner.
     */
    private void doResetPassword(CommandSender sender, String target) {
        LangManager lang = plugin.getLangManager();
        plugin.getDatabaseManager().findPlayerByName(target).thenAccept(record -> {
            if (record.isEmpty()) { lang.send(sender, "general.player-not-found", Map.of("player", target)); return; }
            DatabaseManager.PlayerRecord pr = record.get();
            if (!pr.hasDiscord()) { lang.send(sender, "commands.admin-resetpassword-no-discord", Map.of("player", pr.username())); return; }
            UUID uuid = pr.uuid();
            // Order: wipe the credential first, then the sessions that rode on it; a failure between the two
            // leaves the old session alive but no password, never the reverse.
            plugin.getDatabaseManager().clearPassword(uuid)
                .thenCompose(v -> plugin.getSessionManager().invalidate(uuid))
                .thenRun(() -> {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Player online = Bukkit.getPlayer(uuid);
                        if (online != null) online.kick(lang.component("commands.admin-resetpassword-kick"));
                    });
                    lang.send(sender, "commands.admin-resetpassword-success", Map.of("player", pr.username()));
                    plugin.getLogManager().database(uuid, "PASSWORD_RESET", "By " + sender.getName(), null);
                })
                .exceptionally(e -> {
                    plugin.getLogger().warning("Password reset failed for " + uuid + ": " + e);
                    lang.send(sender, "commands.admin-resetpassword-failed", Map.of("player", pr.username()));
                    return null;
                });
        });
    }

    private void doDeletePlayer(CommandSender sender, String target) {
        LangManager lang = plugin.getLangManager();
        plugin.getDatabaseManager().findPlayerByName(target).thenAccept(record -> {
            if (record.isEmpty()) { lang.send(sender, "general.player-not-found", Map.of("player", target)); return; }
            UUID uuid = record.get().uuid();
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player online = Bukkit.getPlayer(uuid);
                if (online != null) online.kick(lang.component("commands.admin-delete-kick"));
            });
            plugin.getDatabaseManager().deletePlayer(uuid).thenRun(() -> {
                plugin.getAuthManager().cleanup(uuid);
                plugin.getSessionManager().invalidate(uuid);
                lang.send(sender, "commands.admin-delete-success", Map.of("player", target));
                plugin.getLogManager().database(uuid, "PLAYER_DELETED", "By " + sender.getName(), null);
            });
        });
    }

    private void sendUsage(CommandSender sender, String usage) {
        plugin.getLangManager().send(sender, "general.command-usage", Map.of("usage", usage));
    }

    private void sendHelp(CommandSender sender) {
        LangManager lang = plugin.getLangManager();
        sender.sendMessage(lang.component("commands.admin-help-header"));
        sendAdminEntry(sender, "reload", "commands.admin-help-reload");
        sendAdminEntry(sender, "unlock [игрок]", "commands.admin-help-unlock");
        sendAdminEntry(sender, "unblockip [ip]", "commands.admin-help-unblockip");
        sendAdminEntry(sender, "info [игрок]", "commands.admin-help-info");
        sendAdminEntry(sender, "session reset [игрок]", "commands.admin-help-session-reset");
        sendAdminEntry(sender, "resetpassword [игрок]", "commands.admin-help-resetpassword");
        sendAdminEntry(sender, "delete [игрок]", "commands.admin-help-delete");
        sendAdminEntry(sender, "setfirstspawn", "commands.admin-help-setfirstspawn");
        sendAdminEntry(sender, "amnesty", "commands.admin-help-amnesty");
        sender.sendMessage(lang.component("commands.admin-help-footer"));
    }

    private void sendAdminEntry(CommandSender sender, String cmd, String key) {
        LangManager lang = plugin.getLangManager();
        sender.sendMessage(lang.component("commands.admin-help-entry", Map.of("command", cmd, "description", lang.plain(key))));
    }

    private void visibility(CommandSender sender, String[] args) {
        if (args.length < 2 || args.length > 3 || (args.length == 3 && !args[2].equalsIgnoreCase("repair"))) {
            sendUsage(sender, "/loveauthadmin visibility <игрок в сети> [repair]");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            plugin.getLangManager().send(sender, "general.player-not-found", Map.of("player", args[1]));
            return;
        }
        boolean potion = target.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
        boolean authenticated = plugin.getAuthManager().isAuthenticated(target.getUniqueId());
        boolean vanished = target.getMetadata("vanished").stream().anyMatch(value -> value.asBoolean());
        // Check every registered presence provider: an explicit repair must not reveal a vanished player.
        try {
            for (var registration : Bukkit.getServicesManager().getRegistrations(
                    dev.lovelace.lovecore.api.presence.PresenceOracle.class))
                vanished |= registration.getProvider().vanished(target.getUniqueId());
        } catch (LinkageError coreMissingOrOld) {
            // LoveCore is optional; without it only the explicit metadata can report vanish.
        }
        sender.sendMessage("§7" + target.getName() + ": invisible=" + target.isInvisible()
                + ", potion=" + potion + ", vanish=" + vanished + ", authenticated=" + authenticated);
        if (args.length == 2) return;
        if (!authenticated || potion || vanished || target.getGameMode() == org.bukkit.GameMode.SPECTATOR
                || !plugin.getLimboManager().repairStaleInvisibility(target)) {
            sender.sendMessage("§cСброс запрещён: активна авторизация, невидимость или режим наблюдения.");
            return;
        }
        sender.sendMessage("§aЗависший флаг невидимости сброшен для " + target.getName() + ".");
        plugin.getLogger().info(sender.getName() + " repaired stale invisibility for " + target.getUniqueId());
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("loveauth.admin")) return List.of();
        if (args.length == 1) return List.of("help", "reload", "unlock", "unblockip", "session", "info", "resetpassword", "delete", "setfirstspawn", "amnesty", "visibility", "помощь", "перезагрузка", "разблокировать", "разблокироватьайпи", "сессия", "инфо", "удалить", "установитьпервыйспавн", "амнистия");
        if (args.length == 2) {
            String sub = args[0].toLowerCase();
            if (sub.equals("visibility")) return null;
            if (sub.equals("unlock") || sub.equals("resetpassword") || sub.equals("info") || sub.equals("delete") || sub.equals("разблокировать") || sub.equals("инфо") || sub.equals("удалить")) return null;
            if (sub.equals("session") || sub.equals("сессия")) return List.of("reset", "сброс");
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase();
            if (sub.equals("visibility")) return List.of("repair");
            if ((sub.equals("session") || sub.equals("сессия")) && (args[1].equalsIgnoreCase("reset") || args[1].equalsIgnoreCase("сброс"))) return null;
        }
        return List.of();
    }
}
