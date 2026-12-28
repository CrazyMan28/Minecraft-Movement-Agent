package movement;

import com.google.gson.Gson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class Bridge {
    record Command(String token, String action, String direction, String pace, String plan,
                   double blocks, double yaw, double pitch, double x, double z,
                   double y, boolean resume, String facing, double[][] points,
                   String block, String face, String session) {}
    record Request(Command command, CompletableFuture<Object> reply, long expires) {}

    private static final Gson JSON = new Gson();
    static final AtomicReference<Request> pending = new AtomicReference<>();

    static void listen(Path directory) throws IOException {
        Files.createDirectories(directory);
        var socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        String token = HexFormat.of().formatHex(new SecureRandom().generateSeed(32));
        Path session = directory.resolve("session.json");
        Path temp = Files.createTempFile(directory, "session", ".tmp");
        if (Files.getFileStore(temp).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(temp, JSON.toJson(Map.of("port", socket.getLocalPort(), "token", token)));
        Files.move(temp, session, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                if (Files.readString(session).contains(token)) Files.deleteIfExists(session);
            } catch (IOException ignored) {}
        }));
        Thread.ofPlatform().daemon().name("movement-loopback").start(() -> {
            while (!socket.isClosed()) {
                try (Socket client = socket.accept()) {
                    serve(client, token);
                } catch (Exception ignored) {
                    // A malformed or dropped local connection must not stop the listener.
                }
            }
        });
    }

    private static void serve(Socket client, String token) throws Exception {
        client.setSoTimeout(1000);
        var in = client.getInputStream();
        var line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != '\n') {
            if (b < 0 || line.size() >= 2048) return;
            line.write(b);
        }
        Command command = JSON.fromJson(line.toString(StandardCharsets.UTF_8), Command.class);
        if (!token.equals(command.token())) return;
        var request = new Request(command, new CompletableFuture<>(), System.nanoTime() + 1_000_000_000L);
        pending.set(request);
        try {
            Object response = request.reply().get(1500, TimeUnit.MILLISECONDS);
            client.getOutputStream().write((JSON.toJson(response) + "\n").getBytes(StandardCharsets.UTF_8));
        } finally {
            pending.compareAndSet(request, null);
        }
    }
}
