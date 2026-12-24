import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Test tool for e2ee-test.sh: sits between the game clients and the backend and writes down what the backend sees.
 * HTTP goes to N-up.http / N-down.http, WebSocket text to .text, call audio to .voice (length + packet), all unmasked.
 * Usage: java WireTap.java [listen port] [backend port] [folder]
 */
public class WireTap {
    public static void main(String[] a) throws Exception {
        Path dir = Files.createDirectories(Path.of(a[2]));
        try (ServerSocket s = new ServerSocket(Integer.parseInt(a[0]), 100, InetAddress.getLoopbackAddress())) {
            System.out.println("ready");
            for (int n = 1; ; n++) {
                Socket client = s.accept();
                Socket server;
                try { server = new Socket(InetAddress.getLoopbackAddress(), Integer.parseInt(a[1])); }
                catch (java.io.IOException notUp) { client.close(); continue; }
                client.setTcpNoDelay(true);
                server.setTcpNoDelay(true);
                boolean[] webSocket = new boolean[1];
                String name = String.format("%05d", n);
                Thread.ofVirtual().start(() -> pump(client, server, dir.resolve(name + "-up"), webSocket));
                Thread.ofVirtual().start(() -> pump(server, client, dir.resolve(name + "-down"), webSocket));
            }
        }
    }

    private static void pump(Socket from, Socket to, Path file, boolean[] webSocket) {
        try (from; to) {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            boolean up = file.toString().endsWith("-up");
            try (OutputStream http = Files.newOutputStream(Path.of(file + ".http"))) {
                byte[] buf = new byte[16384];
                while (true) {
                    // Byte by byte until a WebSocket handshake ends, so no frame is mistaken for HTTP.
                    int n = head.size() < 8192 ? in.read(buf, 0, 1) : in.read(buf);
                    if (n < 0) return;
                    http.write(buf, 0, n);
                    if (head.size() < 8192) {
                        head.write(buf, 0, n);
                        if (buf[0] == '\n' && head.toString(StandardCharsets.ISO_8859_1).endsWith("\r\n\r\n")) {
                            String h = head.toString(StandardCharsets.ISO_8859_1).toLowerCase();
                            if (h.contains("upgrade: websocket")) { out.write(buf, 0, n); out.flush(); http.flush(); break; }
                            head.reset();
                        }
                    }
                    out.write(buf, 0, n);
                    if (in.available() == 0) { out.flush(); http.flush(); }
                }
            }
            frames(new DataInputStream(in), out, file);
        } catch (java.io.IOException closed) { // either side hung up
        }
    }

    private static void frames(DataInputStream in, OutputStream out, Path file) throws java.io.IOException {
        try (OutputStream text = Files.newOutputStream(Path.of(file + ".text")); DataOutputStream voice = new DataOutputStream(Files.newOutputStream(Path.of(file + ".voice")))) {
            int kind = 0;
            while (true) {
                ByteArrayOutputStream raw = new ByteArrayOutputStream();
                DataOutputStream copy = new DataOutputStream(raw);
                int b0, b1;
                try { b0 = in.readUnsignedByte(); b1 = in.readUnsignedByte(); } catch (EOFException e) { return; }
                copy.write(b0);
                copy.write(b1);
                long len = b1 & 127;
                if (len == 126) { len = in.readUnsignedShort(); copy.writeShort((int) len); }
                else if (len == 127) { len = in.readLong(); copy.writeLong(len); }
                byte[] mask = in.readNBytes((b1 & 128) != 0 ? 4 : 0), data = in.readNBytes(Math.toIntExact(len));
                copy.write(mask);
                copy.write(data);
                out.write(raw.toByteArray());
                out.flush();
                for (int i = 0; mask.length > 0 && i < data.length; i++) data[i] ^= mask[i & 3];
                int op = b0 & 15;
                if (op == 1 || op == 2) kind = op;
                if (op > 2) continue; // ping, pong, close
                if (kind == 2) { voice.writeInt(data.length); voice.write(data); voice.flush(); }
                else { text.write(data); text.flush(); }
            }
        }
    }
}
