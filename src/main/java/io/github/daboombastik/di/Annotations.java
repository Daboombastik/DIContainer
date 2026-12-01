package io.github.daboombastik.di;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The annotations {@link Container} understands. Business code imports them, the container reads them:
 * <pre>
 * import io.github.daboombastik.di.Annotations.Named;
 * import io.github.daboombastik.di.Annotations.Value;
 * </pre>
 * All have RUNTIME retention: that is what makes them visible to reflection at all. With the default (CLASS)
 * an annotation would be in the bytecode, but {@code isAnnotationPresent} would return false.
 */
public final class Annotations {

    private Annotations() {
    }

    /**
     * Marks the constructor {@link Container} should use when a class has several.
     * Not needed when there is only one.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.CONSTRUCTOR)
    public @interface Inject {
    }

    /**
     * The name of a bean, for when one interface has several implementations.
     * <ul>
     *   <li>On an implementation class: {@code @Named("express") class ExpressPayments implements PaymentProvider}
     *       — {@code bind(PaymentProvider.class, ExpressPayments.class)} registers it under that name.</li>
     *   <li>On a constructor parameter: {@code @Named("express") PaymentProvider fast} — asks for that one.</li>
     * </ul>
     * Only names beans. Values come from {@link Value} and {@link Env}.
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.TYPE, ElementType.PARAMETER})
    public @interface Named {
        String value();
    }

    /**
     * A value for a constructor parameter, converted to the parameter type
     * (String, int, long, double, boolean, Duration, enums and their wrappers).
     * <ul>
     *   <li>{@code @Value("8")} — the literal itself;</li>
     *   <li>{@code @Value("${db.poolSize}")} — looked up in {@link Container#config};</li>
     *   <li>{@code @Value("${db.poolSize:8}")} — the same, with a default after the first colon.</li>
     * </ul>
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.PARAMETER)
    public @interface Value {
        String value();
    }

    /**
     * A constructor parameter read from an environment variable, e.g. {@code @Env("DB_URL") String url},
     * converted the same way as {@link Value}. The source is {@code System::getenv} unless replaced with
     * {@link Container#env} (tests cannot set real environment variables).
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.PARAMETER)
    public @interface Env {
        String value();
    }
}
