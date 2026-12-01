/**
 * One implementation, three instances (dev, test, prod) created by named factories in App.
 * No @Named here: a class annotation gives one name, but this class needs three.
 */
public class JdbcDataSource implements DataSource {

    private final String name;
    private final String url;
    private final String user;

    public JdbcDataSource(String name, String url, String user) {
        this.name = name;
        this.url = url;
        this.user = user;
        System.out.println("  [pool " + name + "] opened " + url + " as " + user);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String url() {
        return url;
    }

    @Override
    public void close() {
        System.out.println("  [pool " + name + "] closed");
    }

    @Override
    public String toString() {
        return name + " (" + url + ")";
    }
}
