import io.github.daboombastik.di.Container;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Properties;
import java.util.function.Function;

/**
 * Entry point: the only place that knows about the Container.
 * <p>
 * Same as ../di-app-lazy, plus @Inject: classes that have more than one constructor
 * (ReceiptPrinter, CheckoutService) mark the one the container must use.
 * With a single constructor @Inject is not needed, which is why the other classes have none.
 */
public class App {

    public static void main(String[] args) throws IOException {
        Properties props = load(Path.of(args.length > 0 ? args[0] : "app.properties"));
        // A -Dkey=value system property wins over the file: java -Dapp.profile=prod ...
        Function<String, String> config = key -> System.getProperty(key, props.getProperty(key));

        try (Container container = new Container()
                .config(config)
                .register(Clock.class, Clock.systemDefaultZone())   // for ReceiptPrinter's @Inject constructor

                // Three DataSource singletons: named factories (one class, three settings).
                .bind("dev", DataSource.class, c -> new JdbcDataSource("dev",
                        config.apply("db.dev.url"), config.apply("db.dev.user")))
                .bind("test", DataSource.class, c -> new JdbcDataSource("test",
                        config.apply("db.test.url"), config.apply("db.test.user")))
                .bind("prod", DataSource.class, c -> new JdbcDataSource("prod",
                        config.apply("db.prod.url"), config.apply("db.prod.user")))

                // Three payment systems: the name comes from @Named on each class.
                .bind(PaymentProvider.class, PaymentCard.class)
                .bind(PaymentProvider.class, PaymentSwile.class)
                .bind(PaymentProvider.class, PaymentTest.class)

                .validate(CheckoutService.class)) {

            // CheckoutService and ReceiptPrinter both have two constructors; @Inject decides.
            CheckoutService checkout = container.get(CheckoutService.class);
            System.out.println(checkout.pay("card", new BigDecimal("42.50")));
            System.out.println(checkout.pay("swile", new BigDecimal("12.00")));

            // The other constructor is still there for code outside the container, e.g. a unit test:
            CheckoutService manual = new CheckoutService(new PaymentTest(), container.get(Database.class));
            System.out.println(manual.pay("test", new BigDecimal("1.00")));

            // And without @Inject the container refuses to guess:
            try {
                container.get(LegacyReport.class);
            } catch (Container.DependencyException e) {
                System.out.println("Expected error: " + e.getMessage());
            }
        }
    }

    private static Properties load(Path file) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            props.load(reader);
        }
        return props;
    }
}
