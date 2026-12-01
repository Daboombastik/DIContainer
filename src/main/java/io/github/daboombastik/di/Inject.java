package io.github.daboombastik.di;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the constructor {@link Container} should use when a class has several.
 * <p>
 * RUNTIME retention is what makes it visible to reflection at all; with the
 * default (CLASS) the annotation would be in the bytecode but
 * {@code isAnnotationPresent} would return false.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.CONSTRUCTOR)
public @interface Inject {
}
