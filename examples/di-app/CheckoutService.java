import java.math.BigDecimal;
import java.util.Map;

/**
 * The business logic. Knows nothing about the Container, only what it needs:
 * <ul>
 *   <li>every payment system by name — the customer chooses at runtime;</li>
 *   <li>the database of the current profile.</li>
 * </ul>
 * It can be created by hand in a unit test: {@code new CheckoutService(Map.of("test", fake), db)}.
 */
public class CheckoutService {

    private final Map<String, PaymentProvider> providers;
    private final Database database;

    public CheckoutService(Map<String, PaymentProvider> providers, Database database) {
        this.providers = providers;
        this.database = database;
    }

    public String pay(String method, BigDecimal amount) {
        PaymentProvider provider = providers.get(method);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown payment method '" + method + "', known: " + providers.keySet());
        }
        String receipt = provider.pay(amount);
        database.save(receipt);
        return "Paid " + amount + " by " + method + ", receipt " + receipt;
    }
}
