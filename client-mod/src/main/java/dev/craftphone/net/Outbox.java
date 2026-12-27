package dev.craftphone.net;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Texts that the server has not confirmed yet. They are sent in order per chat, wait here while there is no connection
 * and survive a restart of the game (encrypted, like the messages). Each keeps its id, so one that did arrive although
 * the answer was lost is stored only once. Client thread only.
 */
public final class Outbox {
    /** What sending needs from the outside; replaced in tests. */
    interface Link {
        void send(Item item, BiConsumer<JsonObject, Throwable> done);
        void save(String json);
        void later(Runnable r);
    }

    public static final class Item {
        public String clientId;
        public long conversation;
        public String text;
        public Long replyTo;
        public String replyText;
        /** Why the server refused it for good; the user decides what happens then. Null while it is waiting. */
        public String refused;
        public transient boolean sending;
    }

    private static final Logger LOG = LoggerFactory.getLogger("CraftPhone");
    private static final Gson GSON = new Gson();
    static final int MAX = 200;

    private final Link link;
    private final List<Item> items = new ArrayList<>();
    private final Set<Long> busy = new HashSet<>(); // chats with a text on its way
    private BiConsumer<Item, JsonObject> onSent = (i, m) -> { };
    private boolean retryPlanned;
    private int account; // answers for an account that signed out meanwhile are ignored

    Outbox(Link link) { this.link = link; }

    /** Called with the stored message once a text has arrived at the server. */
    public void onSent(BiConsumer<Item, JsonObject> l) { onSent = l; }

    public List<Item> of(long conversation) { return items.stream().filter(i -> i.conversation == conversation).toList(); }
    public int waiting() { return (int) items.stream().filter(i -> i.refused == null).count(); }

    /** False when too many texts are waiting already. */
    public boolean add(long conversation, String text, Long replyTo, String replyText) {
        if (items.size() >= MAX) return false;
        Item i = new Item();
        i.clientId = UUID.randomUUID().toString();
        i.conversation = conversation;
        i.text = text;
        i.replyTo = replyTo;
        i.replyText = replyText;
        items.add(i);
        save();
        flush();
        return true;
    }

    public void retry(Item i) { i.refused = null; save(); flush(); }
    public void discard(Item i) { if (!i.sending && items.remove(i)) save(); }

    /** Sends what is waiting: after every new text, on every reconnect, and now and then in between. */
    public void flush() {
        Set<Long> seen = new HashSet<>();
        for (Item i : List.copyOf(items)) if (i.refused == null && seen.add(i.conversation) && busy.add(i.conversation)) send(i);
    }

    private void send(Item i) {
        int mine = account;
        i.sending = true;
        link.send(i, (message, error) -> {
            if (mine != account) return;
            i.sending = false;
            busy.remove(i.conversation);
            if (error == null) {
                items.remove(i);
                save();
                onSent.accept(i, message);
                flush();
            } else if (error instanceof ApiException a && a.temporary()) {
                if (!retryPlanned) { retryPlanned = true; link.later(() -> { retryPlanned = false; if (mine == account) flush(); }); }
            } else { // blocked, no longer a member, keys not trusted: waiting would not help
                LOG.info("[CraftPhone] A text was not sent: {}", error.toString());
                i.refused = error.getMessage() == null ? "Not sent" : error.getMessage();
                save();
                flush(); // the ones after it may still go
            }
        });
    }

    private void save() { link.save(GSON.toJson(items)); }

    /** What was still waiting when the game was closed goes before anything written since. */
    void restore(String json) {
        if (json == null) return;
        try {
            List<Item> old = new ArrayList<>(List.of(GSON.fromJson(json, Item[].class)));
            old.removeIf(o -> o == null || o.clientId == null || o.text == null || items.stream().anyMatch(i -> i.clientId.equals(o.clientId)));
            items.addAll(0, old);
        } catch (RuntimeException e) { LOG.warn("[CraftPhone] The unsent texts could not be read: {}", e.toString()); }
        flush();
    }

    /** Signed out: the saved copy stays encrypted on disk for this account. */
    void clear() { account++; items.clear(); busy.clear(); }
}
