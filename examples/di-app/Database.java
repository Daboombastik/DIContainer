import io.github.daboombastik.di.Annotations.Value;

import java.util.Map;

/**
 * Picks the DataSource of the current profile.
 * <ul>
 *   <li>{@code Map<String, DataSource>} — every named DataSource: "dev", "test", "prod";</li>
 *   <li>{@code @Value("${app.profile:dev}")} — the profile from config, "dev" if not set.</li>
 * </ul>
 */
public class Database {

    private final DataSource active;

    public Database(Map<String, DataSource> sources, @Value("${app.profile:dev}") String profile) {
        this.active = sources.get(profile);
        if (active == null) {
            throw new IllegalArgumentException("Unknown profile '" + profile + "', known: " + sources.keySet());
        }
    }

    public DataSource active() {
        return active;
    }

    public void save(String record) {
        System.out.println("  [db " + active.name() + "] saved: " + record);
    }
}
