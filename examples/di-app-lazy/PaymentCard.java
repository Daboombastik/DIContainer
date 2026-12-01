import io.github.daboombastik.di.Annotations.Named;
import io.github.daboombastik.di.Annotations.Value;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * Bank card payments.
 * Settings come from app.properties; the timeout has a default if the key is missing.
 */
@Named("card")
public class PaymentCard implements PaymentProvider {

    private final String gatewayUrl;
    private final Duration timeout;

    public PaymentCard(@Value("${payment.card.url}") String gatewayUrl,
                       @Value("${payment.card.timeout:PT10S}") Duration timeout) {
        this.gatewayUrl = gatewayUrl;
        this.timeout = timeout;
    }

    @Override
    public String pay(BigDecimal amount) {
        System.out.println("  [card] charging " + amount + " via " + gatewayUrl + " (timeout " + timeout + ")");
        return "CARD-" + amount;
    }
}
