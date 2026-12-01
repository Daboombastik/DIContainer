import io.github.daboombastik.di.Annotations.Value;

import java.util.Map;
import java.util.function.Supplier;

/**
 * Picks the DataSource of the current profile.
 * <ul>
 *   <li>{@code Map<String, Supplier<DataSource>>} — every named DataSource ("dev", "test", "prod"),
 *       but as suppliers: nothing is created until {@code get()} is called;</li>
 *   <li>{@code @Value("${app.profile:dev}")} — the profile from config, "dev" if not set.</li>
 * </ul>
 * Only the pool of the active profile is ever opened; the other two never exist.
 * (Compare with ../di-app/Database.java, which takes Map&lt;String, DataSource&gt; and opens all three.)
 */
public class Database {

    private final DataSource active;

    public Database(Map<String, Supplier<DataSource>> sources, @Value("${app.profile:dev}") String profile) {
        Supplier<DataSource> source = sources.get(profile);
        if (source == null) {
            throw new IllegalArgumentException("Unknown profile '" + profile + "', known: " + sources.keySet());
        }
        this.active = source.get();   // <- the only DataSource created
    }

    public DataSource active() {
        return active;
    }

    public void save(String record) {
        System.out.println("  [db " + active.name() + "] saved: " + record);
    }
}
