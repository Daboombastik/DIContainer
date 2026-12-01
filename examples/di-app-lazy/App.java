import io.github.daboombastik.di.Container;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.function.Function;

/**
 * Entry point: the only place that knows about the Container.
 * Every other class just declares what it needs in its constructor.
 * <p>
 * Same as ../di-app/App.java: registration does not change at all. The difference is only in
 * Database, which asks for Map&lt;String, Supplier&lt;DataSource&gt;&gt;, so only the active pool is opened.
 */
public class App {

    public static void main(String[] args) throws IOException {
        Properties props = load(Path.of(args.length > 0 ? args[0] : "app.properties"));
        // A -Dkey=value system property wins over the file: java -Dapp.profile=prod ...
        Function<String, String> config = key -> System.getProperty(key, props.getProperty(key));

        try (Container container = new Container()
                .config(config)

                // 1. Three DataSource singletons. Same class, different settings,
                //    so they are named factories: the name is the first argument.
                .bind("dev", DataSource.class, c -> new JdbcDataSource("dev",
                        config.apply("db.dev.url"), config.apply("db.dev.user")))
                .bind("test", DataSource.class, c -> new JdbcDataSource("test",
                        config.apply("db.test.url"), config.apply("db.test.user")))
                .bind("prod", DataSource.class, c -> new JdbcDataSource("prod",
                        config.apply("db.prod.url"), config.apply("db.prod.user")))

                // 2. Three payment systems. Different classes, so the name comes
                //    from @Named on each class: "card", "swile", "test".
                .bind(PaymentProvider.class, PaymentCard.class)
                .bind(PaymentProvider.class, PaymentSwile.class)
                .bind(PaymentProvider.class, PaymentTest.class)

                // Check the whole graph before creating anything: missing config,
                // missing env variables, unbound interfaces — all reported at once.
                .validate(CheckoutService.class)) {

            // The rest of the application is just "get the top object and use it".
            CheckoutService checkout = container.get(CheckoutService.class);

            System.out.println("Active database: " + container.get(Database.class).active());
            System.out.println(checkout.pay("card", new BigDecimal("42.50")));
            System.out.println(checkout.pay("swile", new BigDecimal("12.00")));
            System.out.println(checkout.pay("test", new BigDecimal("1.00")));

            // A concrete implementation can be fetched by its own class:
            // the same instance CheckoutService got through the Map.
            PaymentTest fake = container.get(PaymentTest.class);
            System.out.println("Recorded by PaymentTest: " + fake.payments());

        } // close(): only the DataSource that was actually created gets closed
    }

    private static Properties load(Path file) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            props.load(reader);
        }
        return props;
    }
}
