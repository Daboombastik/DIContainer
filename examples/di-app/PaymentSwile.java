import io.github.daboombastik.di.Env;
import io.github.daboombastik.di.Named;
import io.github.daboombastik.di.Value;

import java.math.BigDecimal;

/**
 * Swile meal-voucher payments.
 * The API token is a secret, so it comes from an environment variable, not from the properties file.
 */
@Named("swile")
public class PaymentSwile implements PaymentProvider {

    private final String token;
    private final int maxPerDay;

    public PaymentSwile(@Env("SWILE_TOKEN") String token,
                        @Value("25") int maxPerDay) {
        this.token = token;
        this.maxPerDay = maxPerDay;
    }

    @Override
    public String pay(BigDecimal amount) {
        if (amount.compareTo(BigDecimal.valueOf(maxPerDay)) > 0) {
            throw new IllegalArgumentException("Swile limit is " + maxPerDay + " per day");
        }
        System.out.println("  [swile] charging " + amount + " with token " + token.substring(0, 4) + "...");
        return "SWILE-" + amount;
    }
}
