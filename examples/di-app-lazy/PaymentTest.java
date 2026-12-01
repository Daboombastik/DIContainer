import io.github.daboombastik.di.Annotations.Named;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * A fake payment system: charges nothing, only remembers what was asked.
 * Handy in dev and in tests. No dependencies, nothing to configure.
 * <p>
 * "test" is also the name of a DataSource: names are unique per type, not globally.
 */
@Named("test")
public class PaymentTest implements PaymentProvider {

    private final List<BigDecimal> payments = new ArrayList<>();

    @Override
    public String pay(BigDecimal amount) {
        payments.add(amount);
        System.out.println("  [test] pretending to charge " + amount);
        return "TEST-" + payments.size();
    }

    public List<BigDecimal> payments() {
        return List.copyOf(payments);
    }
}
