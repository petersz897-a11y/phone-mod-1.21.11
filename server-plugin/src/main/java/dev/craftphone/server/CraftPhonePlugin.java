package dev.craftphone.server;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The Minecraft side: commands, and showing players what the {@link Bridge} has for them. */
public final class CraftPhonePlugin extends JavaPlugin implements Listener, Bridge.Game {
    private static final String USE = "phoneos.use", ADMIN = "phoneos.admin", OLD_NAME = "CraftPhone";
    private static final long OLD_MS = 120_000;
    private Bridge bridge;

    @Override public void onEnable() {
        if (getServer().getPluginManager().getPlugin(OLD_NAME) != null) { // both would answer with the same account and keys
            getSLF4JLogger().error("Not started: delete the old CraftPhoneServer jar from the plugins folder and restart. PhoneOS replaces it and takes over its data");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            if (OldFolder.takeOver(getDataFolder().toPath().resolveSibling(OLD_NAME), getDataFolder().toPath())) getSLF4JLogger().info("Took over the settings and messages of the CraftPhone plugin");
        } catch (IOException e) {
            getSLF4JLogger().error("Not started: could not rename the folder plugins/CraftPhone to plugins/PhoneOS. Rename it yourself and restart", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        saveDefaultConfig();
        FileConfiguration c = getConfig();
        try {
            Settings s = new Settings(c.getString("relay.url"), c.getString("relay.name"), c.getString("relay.secret"), c.getInt("limits.messages-per-minute"),
                    c.getInt("limits.max-length"), c.getInt("limits.incoming-per-minute"), c.getInt("limits.keep-trying-hours"));
            bridge = new Bridge(s, getDataFolder().toPath(), this, getSLF4JLogger());
        } catch (IllegalArgumentException e) {
            getSLF4JLogger().warn("Not started: {}. Edit plugins/PhoneOS/config.yml and restart", e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        } catch (IOException e) {
            getSLF4JLogger().error("Not started: the saved messages could not be read", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        for (Player p : Bukkit.getOnlinePlayers()) bridge.joined(p.getUniqueId(), p.getName());
        bridge.start();
    }

    @Override public void onDisable() { if (bridge != null) bridge.close(); }

    @EventHandler public void onJoin(PlayerJoinEvent e) { bridge.joined(e.getPlayer().getUniqueId(), e.getPlayer().getName()); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { bridge.left(e.getPlayer().getUniqueId()); }

    // ---- showing ----

    @Override public CompletableFuture<Boolean> show(UUID player, Bridge.Kind kind, String contact, String text, long at) {
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        if (!isEnabled()) { done.complete(false); return done; }
        Bukkit.getScheduler().runTask(this, () -> {
            Player p = Bukkit.getPlayer(player);
            boolean there = p != null && p.hasPermission(USE);
            if (there) switch (kind) {
                case FROM_PHONE -> p.sendMessage(message(contact, text, at));
                case FAILED -> p.sendMessage(line(text, NamedTextColor.RED));
                case DELIVERED -> p.sendMessage(line("Delivered to " + contact, NamedTextColor.GREEN)); // above the hotbar, chat lines would cover it
            }
            done.complete(there);
        });
        return done;
    }

    private static Component message(String contact, String text, long at) {
        long age = System.currentTimeMillis() - at;
        String when = age < OLD_MS ? "" : age < 7_200_000 ? " (" + age / 60_000 + " min ago)" : " (" + age / 3_600_000 + " h ago)";
        return line("", NamedTextColor.WHITE)
                .append(Component.text(contact + when + ": ", NamedTextColor.AQUA).hoverEvent(HoverEvent.showText(Component.text("Click to answer")))
                        .clickEvent(ClickEvent.suggestCommand("/phone msg " + contact + " ")))
                .append(Component.text(text, NamedTextColor.WHITE));
    }

    private static Component line(String text, NamedTextColor color) { return Component.text("[Phone] ", NamedTextColor.DARK_AQUA).append(Component.text(text, color)); }

    @Override public void tellAdmins(String text) {
        if (isEnabled()) Bukkit.getScheduler().runTask(this, () -> { for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission(ADMIN)) p.sendMessage(line(text, NamedTextColor.YELLOW)); });
    }

    private void answer(CommandSender to, CompletableFuture<String> text) {
        text.whenComplete((t, e) -> {
            if (e != null) getSLF4JLogger().warn("A command failed", e);
            if (isEnabled()) Bukkit.getScheduler().runTask(this, () -> to.sendMessage(line(e == null ? t : "Something went wrong. See the server log", NamedTextColor.GRAY)));
        });
    }

    // ---- commands ----

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String what = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = what.equals("add") || what.equals("remove");
        if (!sender.hasPermission(admin ? ADMIN : USE)) { say(sender, "You are not allowed to do that"); return true; }
        if (admin) {
            if (args.length != 2) say(sender, "Use /phone " + what + " <PhoneOS username>");
            else answer(sender, what.equals("add") ? bridge.add(args[1]) : bridge.remove(args[1]));
            return true;
        }
        if (what.equals("contacts")) {
            List<String> names = bridge.contactNames();
            say(sender, names.isEmpty() ? "This server has no contacts yet" : "Contacts: " + String.join(", ", names));
        } else if (what.equals("help") || !List.of("msg", "r", "block", "unblock", "status").contains(what)) help(sender);
        else if (!(sender instanceof Player p)) say(sender, "Only players can do that");
        else playerCommand(p, what, args);
        return true;
    }

    private void playerCommand(Player p, String what, String[] args) {
        UUID id = p.getUniqueId();
        switch (what) {
            case "msg" -> {
                if (args.length < 3) say(p, "Use /phone msg <contact> <text>");
                else answer(p, bridge.send(id, p.getName(), args[1], rest(args, 2)));
            }
            case "r" -> {
                if (args.length < 2) say(p, "Use /phone r <text>");
                else answer(p, bridge.send(id, p.getName(), null, rest(args, 1)));
            }
            case "status" -> answer(p, bridge.status(id));
            default -> {
                if (args.length != 2) say(p, "Use /phone " + what + " <contact>");
                else answer(p, bridge.block(id, args[1], what.equals("block")));
            }
        }
    }

    private static String rest(String[] args, int from) { return String.join(" ", Arrays.copyOfRange(args, from, args.length)); }
    private static void say(CommandSender to, String text) { to.sendMessage(line(text, NamedTextColor.GRAY)); }

    private static void help(CommandSender s) {
        say(s, "/phone msg <contact> <text> - write to a phone");
        say(s, "/phone r <text> - answer the last one who wrote");
        say(s, "/phone contacts, /phone status, /phone block <contact>, /phone unblock <contact>");
        if (s.hasPermission(ADMIN)) say(s, "/phone add <username>, /phone remove <username> - this server's contacts");
        say(s, "Messages are encrypted on the way. This server and the other phone can read them.");
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = args.length == 1 ? sender.hasPermission(ADMIN) ? List.of("msg", "r", "contacts", "status", "block", "unblock", "add", "remove") : List.of("msg", "r", "contacts", "status", "block", "unblock")
                : args.length == 2 && List.of("msg", "block", "unblock", "remove").contains(args[0].toLowerCase(Locale.ROOT)) ? bridge.contactNames() : List.of();
        String start = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(start)).toList();
    }
}
