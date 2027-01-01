package dev.craftphone.e2ee;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** What a device keeps between game sessions, stored only through {@link SecretFiles}. */
final class DeviceData {
    /** The device's identity, its unused key packages and whose keys it has seen. */
    static final class State {
        MlsKeys.Device device;
        MlsKeys.Package lastResort;
        List<MlsKeys.Package> packages = new ArrayList<>();
        Map<Long, Pin> pins = new HashMap<>();
        String notice;
    }

    /** The device keys the user accepted for a person: the first ones seen, or the ones compared. {@code changed} stays until they look. */
    static final class Pin {
        Set<String> keys = new HashSet<>();
        boolean changed, verified;
    }

    /**
     * A readable message with who really wrote it and what it answers, so the server can't present it differently.
     * {@code unknownKey} is the sender's key when the user had not accepted it yet.
     */
    record Text(long from, Long replyTo, String text, String unknownKey) {
        @Override public String toString() { return "Text"; } // never the message
    }

    /**
     * One conversation: the group, the readable messages (an encrypted message opens only once, so its text has to be
     * kept here) and how far the server's log was processed. One file, so these can never disagree after a crash.
     * shortcut: rewritten for every message; split off old messages when histories reach tens of thousands.
     */
    static final class Chat {
        String device; // the device this group state belongs to
        long generation, cursor, cursorAt;
        byte[] group;
        long pendingGeneration, pendingEpoch;
        byte[] pendingGroup; // our own group change, until the server's log shows whether it was accepted
        Set<Long> people = new HashSet<>(); // in the last group we were part of
        Set<Long> expected; // who the user knows to be in this chat: the members first shown, then those they accepted
        Set<Long> strangers = new HashSet<>(); // anyone else who ever got keys to it, until the user looked
        Set<Long> unlisted = new HashSet<>(); // were expected and still have keys, but the server no longer names them as members
        boolean guarded; // someone in it was verified at some time: strangers stop it, also when that person is gone
        Map<Long, Text> texts = new TreeMap<>();
        Map<String, Text> outbox = new HashMap<>(); // sent but not confirmed, by clientId
        transient long id, checked, checkedEdit;
        transient MlsGroup live;

        void reset() {
            generation = cursor = cursorAt = checked = checkedEdit = 0;
            group = pendingGroup = null;
            live = null;
            texts.clear();
            outbox.clear();
        }
    }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().registerTypeAdapter(byte[].class, new TypeAdapter<byte[]>() {
        @Override public void write(JsonWriter out, byte[] v) throws IOException { if (v == null) out.nullValue(); else out.value(Base64.getEncoder().encodeToString(v)); }
        @Override public byte[] read(JsonReader in) throws IOException {
            if (in.peek() == com.google.gson.stream.JsonToken.NULL) { in.nextNull(); return null; }
            return Base64.getDecoder().decode(in.nextString());
        }
    }).registerTypeAdapterFactory(new RecordReader()).create();

    private DeviceData() {}

    /** Null when there is no such file; throws when it is damaged. */
    static <T> T load(SecretFiles files, String name, Class<T> type) {
        byte[] raw = files.read(name);
        if (raw == null) return null;
        try { return GSON.fromJson(new String(raw, StandardCharsets.UTF_8), type); }
        catch (RuntimeException e) { throw new E2eeException("An encrypted file is damaged", e); }
    }

    static void save(SecretFiles files, String name, Object value) { files.write(name, GSON.toJson(value).getBytes(StandardCharsets.UTF_8)); }
}
