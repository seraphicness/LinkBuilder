package dev.seraphicness.linkbuilder.paper;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import dev.seraphicness.linkbuilder.common.i18n.Tr;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Server-side texts. Each player reads their own client language. The built-in files can be changed
 * key by key, and languages added, with {@code plugins/LinkBuilder/lang/<locale>.json}.
 */
public final class Lang {

    private static final List<String> BUILT_IN = List.of("ko_kr", "en_us");
    private static volatile Lang current = new Lang(Map.of(), "en_us", "en_us");

    private final Map<String, Map<String, String>> languages;
    private final String fallback, console;

    private Lang(Map<String, Map<String, String>> languages, String fallback, String console) {
        this.languages = languages;
        this.fallback = fallback;
        this.console = console;
    }

    public static void load(JavaPlugin plugin) {
        Map<String, Map<String, String>> all = new HashMap<>();
        Path dir = plugin.getDataFolder().toPath().resolve("lang");
        try {
            // Copies to look keys up in; they are rewritten on every start and never read.
            Path reference = Files.createDirectories(dir.resolve("default"));
            for (String id : BUILT_IN) {
                try (InputStream in = plugin.getResource("lang/" + id + ".json")) {
                    byte[] bytes = in.readAllBytes();
                    all.put(id, parse(new String(bytes, StandardCharsets.UTF_8)));
                    Files.copy(new java.io.ByteArrayInputStream(bytes), reference.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
                    String id = f.getFileName().toString().replace(".json", "").toLowerCase(Locale.ROOT);
                    try {
                        all.computeIfAbsent(id, k -> new HashMap<>()).putAll(parse(Files.readString(f)));
                    } catch (IOException | JsonParseException e) {
                        plugin.getLogger().warning("Cannot read " + f + ": " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Language files: " + e);
        }
        current = new Lang(all, id(plugin.getConfig().getString("language.default", "en_us")),
                id(plugin.getConfig().getString("language.console", "ko_kr")));
    }

    private static Map<String, String> parse(String json) {
        Map<String, String> m = new Gson().fromJson(json, new TypeToken<HashMap<String, String>>() {
        }.getType());
        return m == null ? new HashMap<>() : m;
    }

    private static String id(String locale) {
        return locale.toLowerCase(Locale.ROOT).replace('-', '_');
    }

    public static String render(String text, CommandSender reader) {
        if (!Tr.isPacked(text)) {
            return text;
        }
        Lang l = current;
        return Tr.render(text, l.templates(reader instanceof Player p ? id(p.locale().toString()) : l.console)::get);
    }

    /** For the server log. */
    public static String console(String text) {
        Lang l = current;
        return Tr.render(text, l.templates(l.console)::get);
    }

    private interface Templates {
        String get(String key);
    }

    private Templates templates(String locale) {
        Map<String, String> chosen = languages.get(locale);
        if (chosen == null) {
            // "en_gb" reads "en_us".
            String language = locale.split("_")[0] + "_";
            chosen = languages.entrySet().stream().filter(e -> e.getKey().startsWith(language)).map(Map.Entry::getValue)
                    .findFirst().orElse(languages.getOrDefault(fallback, Map.of()));
        }
        Map<String, String> first = chosen, second = languages.getOrDefault(fallback, Map.of()), last = languages.getOrDefault("en_us", Map.of());
        return key -> {
            String v = first.get(key);
            if (v == null) {
                v = second.get(key);
            }
            return v != null ? v : last.getOrDefault(key, key);
        };
    }
}
