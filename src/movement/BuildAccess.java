package movement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Profile-local opt-in. No DNS lookups, suffix matching or implicit grants. */
final class BuildAccess {
    private final Set<String> servers;

    private BuildAccess(Set<String> servers) {
        this.servers = Set.copyOf(servers);
    }

    static BuildAccess load(Path directory) {
        var file = directory.resolve("building-servers.txt");
        if (!Files.isRegularFile(file)) return new BuildAccess(Set.of());
        try {
            if (Files.size(file) > 65536) throw new IOException();
            var names = new HashSet<String>();
            for (String line : Files.readString(file).replaceFirst("^\uFEFF", "").lines().toList()) {
                String name = line.strip();
                if (name.isEmpty() || name.startsWith("#")) continue;
                if (name.equals("*")) names.add("*");
                else {
                    String key = address(name);
                    if (key == null) throw new IOException();
                    names.add(key);
                }
            }
            if (names.contains("*") && names.size() != 1) throw new IOException();
            return new BuildAccess(names);
        } catch (IOException | SecurityException invalid) {
            System.err.println("Movement Agent: invalid building-servers.txt, remote building disabled");
            return new BuildAccess(Set.of());
        }
    }

    private static String address(String value) {
        if (value == null || value.isBlank() || value.indexOf('*') >= 0
                || value.chars().anyMatch(Character::isWhitespace)) return null;
        String key = value.toLowerCase(Locale.ROOT);
        // A bare IPv6 literal must never lose its last segment.
        if (key.endsWith(":25565") && (key.indexOf(':') == key.lastIndexOf(':')
                || key.endsWith("]:25565"))) key = key.substring(0, key.length() - 6);
        return key.isEmpty() ? null : key;
    }

    boolean allServers() {
        return servers.contains("*");
    }

    boolean allows(String server) {
        if (servers.isEmpty()) return false;
        String key = address(server);
        return key != null && (allServers() || servers.contains(key));
    }
}
