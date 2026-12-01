package io.github.daboombastik.di;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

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
