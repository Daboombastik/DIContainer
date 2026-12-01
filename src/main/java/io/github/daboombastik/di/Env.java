package io.github.daboombastik.di;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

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
