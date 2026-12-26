package dev.craftphone.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.brigadier.suggestion.Suggestion;
import dev.craftphone.net.BackendClient;
import dev.craftphone.os.PhoneOS;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
//? if >=1.19.3
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
//? end
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The packaged plugin on a real Paper server, the real relay, and this client as both ends: the player who types
 * commands on the server, and the phone those messages go to. Started by paper-test.sh.
 */
final class PaperCheck {
    static final String SERVER = "PaperTestSMP", INVITE = "paper-test-invite";
    private static final String ADDRESS = "127.0.0.1:18565";
    private final ClientGameTestContext ctx;
    private final String relay, phone = "mc_" + UUID.randomUUID().toString().substring(0, 6);
    private final BiConsumer<Boolean, String> check;
    private final List<String> chat = new CopyOnWriteArrayList<>();

    PaperCheck(ClientGameTestContext ctx, String relay, BiConsumer<Boolean, String> check) { this.ctx = ctx; this.relay = relay; this.check = check; }

    private boolean waitFor(BooleanSupplier done) { return TwoClients.waitFor(ctx, done, 400); }
    private void command(String text) { ctx.runOnClient(c -> c.player.networkHandler.sendChatCommand(text)); }
    private boolean notified(String text) { return PhoneOS.get().notifications().all().stream().anyMatch(n -> (n.title() + " " + n.body()).contains(text)); }

    private void sees(String text, String what) {
        boolean there = waitFor(() -> chat.stream().anyMatch(l -> l.contains(text)));
        check.accept(there, "Paper: " + what + (there ? "" : " - expected \"" + text + "\" in " + chat));
    }

    private void join() {
        ctx.runOnClient(c -> ConnectScreen.connect(new TitleScreen(), c, ServerAddress.parse(ADDRESS), new ServerInfo("Paper", ADDRESS, ServerInfo.ServerType.OTHER), false, null));
        check.accept(TwoClients.waitFor(ctx, () -> {
            var c = net.minecraft.client.MinecraftClient.getInstance();
            return c.player != null && c.currentScreen == null;
        }, 1200), "Paper: joined the server");
        ctx.waitTicks(40);
    }

    private void leave() {
        ctx.runOnClient(c -> { c.world.disconnect(Text.literal("test")); c.disconnect(new TitleScreen(), false); });
        ctx.waitTicks(40);
    }

    private List<String> suggestions(String typed) {
        var pending = ctx.computeOnClient(c -> {
            var handler = c.player.networkHandler;
            return handler.getCommandDispatcher().getCompletionSuggestions(handler.getCommandDispatcher().parse(typed, handler.getCommandSource()));
        });
        waitFor(pending::isDone);
        return pending.isDone() ? pending.join().getList().stream().map(Suggestion::getText).toList() : List.of();
    }

    void run() {
        //? if >=1.19.3
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> chat.add(message.getString()));
        //? end
        ctx.runOnClient(c -> {
            if (PhoneOS.get().backend().signedIn()) PhoneOS.get().backend().logout();
            PhoneOS.get().settings().backendUrl = relay;
            PhoneOS.get().backend().register(phone, "Alex", "paper-test-password", "wrong code");
        });
        ctx.waitTicks(40);
        check.accept(!ctx.computeOnClient(c -> PhoneOS.get().backend().signedIn()), "Paper: no account without the invite code");
        ctx.runOnClient(c -> PhoneOS.get().backend().register(phone, "Alex", "paper-test-password", INVITE));
        check.accept(waitFor(() -> PhoneOS.get().backend().state() == BackendClient.State.ONLINE), "Paper: the phone registered with the invite code");
        ctx.waitTicks(40); // its encryption keys

        join();
        connectPhone();
        String player = ctx.computeOnClient(c -> c.player.getName().getString());
        messages(player);
        whileAway(player);
        limitsAndRights();
        leave();
        ctx.runOnClient(c -> { PhoneOS.get().backend().logout(); PhoneOS.get().settings().backendUrl = "http://localhost:8080"; PhoneOS.get().saveSettings(); });
    }

    private void connectPhone() {
        command("phone help");
        sees("/phone msg <contact> <text>", "/phone help explains the commands");
        command("phone contacts");
        sees("no contacts yet", "/phone contacts is empty at first");
        command("phone add " + phone);
        sees("Asked " + phone, "/phone add asks the phone");
        check.accept(waitFor(() -> notified(SERVER)), "Paper: the phone shows the server's request");
        ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/friends/requests").thenAccept(r -> {
            for (JsonElement e : r.getAsJsonObject().getAsJsonArray("incoming")) PhoneOS.get().backend().post("/api/v1/friends/requests/" + e.getAsJsonObject().get("id").getAsLong() + "/accept", null);
        }));
        sees(phone + " is now a contact of this server", "an operator is told that the phone accepted");
        check.accept(suggestions("phone ").containsAll(List.of("msg", "r", "status", "add")), "Paper: Tab offers the subcommands");
        check.accept(suggestions("phone msg ").contains(phone), "Paper: Tab offers the contact");
    }

    private long conversation() {
        long[] id = {0};
        ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/conversations").thenAccept(r -> {
            for (JsonElement e : r.getAsJsonArray()) id[0] = e.getAsJsonObject().get("id").getAsLong();
        }));
        waitFor(() -> id[0] != 0);
        return id[0];
    }

    private void typeOnPhone(long conv, String text) {
        TwoClients.openPhone(ctx, "messages", String.valueOf(conv));
        ctx.waitTicks(30);
        ctx.getInput().typeChars(text);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitTicks(20);
    }

    private void messages(String player) {
        command("phone msg " + phone + " hello <red>from</red> Paper");
        sees("To " + phone + ": hello <red>from</red> Paper", "the sender sees what was sent");
        check.accept(waitFor(() -> notified("[" + player + "@" + SERVER + "] hello <red>from</red> Paper")), "Paper: the message arrived on the phone, with the player's name, tags as plain text");
        sees("Delivered to " + phone, "the sender sees \"Delivered\" in the chat");
        ctx.takeScreenshot("craftphone-79-paper-delivered");
        long conv = conversation();
        typeOnPhone(conv, "Hi back from the phone");
        ctx.takeScreenshot("craftphone-80-paper-phone");
        sees(phone + ": Hi back from the phone", "the phone's answer is in the player's chat");
        ctx.setScreen(() -> null);
        ctx.waitTicks(5);
        ctx.takeScreenshot("craftphone-81-paper-chat");
        command("phone r answered with r");
        check.accept(waitFor(() -> notified("] answered with r")), "Paper: /phone r reaches the one who wrote last");
        command("phone status");
        sees("Connected to the relay. Your messages: 0 waiting", "/phone status");
    }

    private void whileAway(String player) {
        long conv = conversation();
        leave();
        chat.clear();
        typeOnPhone(conv, "for when you are back");
        check.accept(waitFor(() -> PhoneOS.get().backend().signedIn()), "Paper: the phone keeps working on no server at all");
        String[] all = {""};
        for (int i = 0; i < 20 && !all[0].contains("gets this when they join"); i++) {
            ctx.runOnClient(c -> PhoneOS.get().backend().get("/api/v1/conversations/" + conv + "/messages").thenAccept(r -> all[0] = r.toString()));
            ctx.waitTicks(10);
        }
        check.accept(all[0].contains(player + " is not on " + SERVER + " right now and gets this when they join"), "Paper: the phone is told that the player is away");
        ctx.setScreen(TitleScreen::new);
        join();
        sees(phone + ": for when you are back", "the player gets the message on joining");
    }

    private void limitsAndRights() {
        chat.clear();
        command("phone block " + phone);
        sees(phone + " can no longer write to you", "/phone block");
        command("phone unblock " + phone);
        sees(phone + " can write to you again", "/phone unblock");
        for (int i = 0; i < 12; i++) { command("phone msg " + phone + " quick " + i); ctx.waitTicks(25); } // slower than Minecraft's own spam kick
        sees("You are sending too many messages", "the limit for one player holds");
        command("deop " + ctx.computeOnClient(c -> c.player.getName().getString()));
        ctx.waitTicks(20);
        command("phone remove " + phone);
        sees("You are not allowed to do that", "a normal player can't change the contacts");
        check.accept(!suggestions("phone ").contains("add"), "Paper: Tab hides operator commands from a normal player");
    }
}
