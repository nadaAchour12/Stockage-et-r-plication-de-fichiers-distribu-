package dfs.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Analyse simple des arguments : {@code --cle valeur}, {@code --drapeau} et arguments positionnels. */
public final class Args {
    private final Map<String, String> options = new HashMap<>();
    private final List<String> positional = new ArrayList<>();

    public Args(String[] argv, String... flagsWithoutValue) {
        List<String> flags = List.of(flagsWithoutValue);
        for (int i = 0; i < argv.length; i++) {
            String a = argv[i];
            if (a.startsWith("--")) {
                String key = a.substring(2);
                if (flags.contains(key) || i + 1 >= argv.length) {
                    options.put(key, "true");
                } else {
                    options.put(key, argv[++i]);
                }
            } else {
                positional.add(a);
            }
        }
    }

    public String get(String key, String def) { return options.getOrDefault(key, def); }
    public int getInt(String key, int def) { return options.containsKey(key) ? Integer.parseInt(options.get(key)) : def; }
    public long getLong(String key, long def) { return options.containsKey(key) ? Long.parseLong(options.get(key)) : def; }
    public boolean has(String key) { return options.containsKey(key); }
    public List<String> positional() { return positional; }
}
