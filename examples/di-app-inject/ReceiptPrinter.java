import io.github.daboombastik.di.Annotations.Inject;
import io.github.daboombastik.di.Annotations.Value;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Case 1 for @Inject: a convenience constructor for using the class by hand.
 * <p>
 * {@code new ReceiptPrinter()} is handy in a quick script or a unit test. The container must not pick it:
 * it would silently ignore the configured header and the registered Clock. @Inject points at the other one.
 */
public class ReceiptPrinter {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final String header;
    private final Clock clock;

    /** For manual use: default header, system clock. */
    public ReceiptPrinter() {
        this("RECEIPT", Clock.systemDefaultZone());
    }

    /** For the container: header from config, Clock registered in App. */
    @Inject
    public ReceiptPrinter(@Value("${receipt.header:RECEIPT}") String header, Clock clock) {
        this.header = header;
        this.clock = clock;
    }

    public String print(String method, BigDecimal amount, String receiptId) {
        return "[" + header + "] " + LocalDateTime.now(clock).format(TIME)
                + " | " + method + " | " + amount + " | " + receiptId;
    }
}
