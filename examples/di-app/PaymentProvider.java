import java.math.BigDecimal;

/** A payment system. Implementations: PaymentCard ("card"), PaymentSwile ("swile"), PaymentTest ("test"). */
public interface PaymentProvider {

    /** @return a receipt id */
    String pay(BigDecimal amount);
}
