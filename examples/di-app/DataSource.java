/**
 * A connection pool to one database. AutoCloseable, so Container.close() releases it on shutdown.
 * (A stand-in for javax.sql.DataSource, to keep the example free of JDBC drivers.)
 */
public interface DataSource extends AutoCloseable {

    String name();

    String url();

    @Override
    void close();
}
