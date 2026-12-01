/**
 * A minimal, dependency-free dependency-injection container with constructor injection.
 * <p>
 * The container builds your classes by reflection. If your application is itself a named module,
 * open the packages with injected classes to this module, e.g. {@code opens com.example.shop to io.github.daboombastik.di;}
 * (only needed for non-public constructors or non-exported packages).
 *
 * @see io.github.daboombastik.di.Container
 */
module io.github.daboombastik.di {
    exports io.github.daboombastik.di;
}
