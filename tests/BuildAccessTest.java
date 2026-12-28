package movement;

import java.nio.file.Files;

public final class BuildAccessTest {
    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("build-access-test");
        var file = dir.resolve("building-servers.txt");
        var legacy = dir.resolve("allow-multiplayer");
        try {
            assert !BuildAccess.load(dir).allows("one.example");
            Files.createFile(legacy);
            assert !BuildAccess.load(dir).allows("one.example");
            Files.writeString(file, "\uFEFF# addresses\n ONE.example:25565\nother.example:25566\n");
            var selected = BuildAccess.load(dir);
            assert selected.allows("one.example");
            assert selected.allows("ONE.EXAMPLE:25565");
            assert selected.allows("other.example:25566");
            assert !selected.allows("other.example");
            assert !selected.allows("one.example:25566");
            assert !selected.allows("one.example.invalid");
            assert !selected.allows("sub.one.example");
            assert !selected.allows(null);
            for (var invalid : new String[]{"", "# disabled", "*.example", "*\none.example", "one.example\nbad entry"}) {
                Files.writeString(file, invalid);
                var access = BuildAccess.load(dir);
                assert !access.allServers() && !access.allows("one.example");
            }
            Files.writeString(file, "# all\r\n*\r\n");
            var open = BuildAccess.load(dir);
            assert open.allServers() && open.allows("two.example:2468") && open.allows("[::1]:25565");
            assert !selected.allows("two.example:2468");
            Files.delete(file);
            assert !BuildAccess.load(dir).allServers();
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(dir);
        }
    }
}
