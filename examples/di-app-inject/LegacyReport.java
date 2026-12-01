/**
 * What happens WITHOUT @Inject: two constructors and no mark.
 * <p>
 * The container does not guess (the order of getDeclaredConstructors() is not even guaranteed by the JVM),
 * it fails with "LegacyReport has 2 constructors, mark the one to use with @Inject".
 * App asks for it on purpose to show the message.
 */
public class LegacyReport {

    private final Database database;

    public LegacyReport() {
        this.database = null;
    }

    public LegacyReport(Database database) {
        this.database = database;
    }

    public String title() {
        return database == null ? "offline report" : "report for " + database.active();
    }
}
