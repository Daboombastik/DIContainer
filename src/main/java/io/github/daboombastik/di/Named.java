package io.github.daboombastik.di;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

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
