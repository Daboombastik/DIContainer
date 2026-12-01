import io.github.daboombastik.di.Annotations.Inject;

import java.math.BigDecimal;
import java.util.Map;

/**
 * The business logic. Knows nothing about the Container, only what it needs.
 * <p>
 * Case 2 for @Inject: a constructor for unit tests. A test usually wants one fake payment system,
 * not a whole map of them, so there is a shorter constructor for that. The container uses the
 * one marked @Inject; without the mark it would refuse to guess ("has 2 constructors").
 */
public class CheckoutService {

    private final Map<String, PaymentProvider> providers;
    private final Database database;
    private final ReceiptPrinter printer;

    /** For the container: every payment system by name, chosen at runtime. */
    @Inject
    public CheckoutService(Map<String, PaymentProvider> providers, Database database, ReceiptPrinter printer) {
        this.providers = providers;
        this.database = database;
        this.printer = printer;
    }

    /** For unit tests: {@code new CheckoutService(new PaymentTest(), database)}, available as "test". */
    public CheckoutService(PaymentProvider single, Database database) {
        this(Map.of("test", single), database, new ReceiptPrinter());
    }

    public String pay(String method, BigDecimal amount) {
        PaymentProvider provider = providers.get(method);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown payment method '" + method + "', known: " + providers.keySet());
        }
        String receipt = provider.pay(amount);
        database.save(receipt);
        return printer.print(method, amount, receipt);
    }
}
