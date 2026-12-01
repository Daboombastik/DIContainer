# DIContainer

A minimal, dependency-free dependency-injection container with constructor injection.
Written to show that there is no magic behind DI: a `Map` from type to recipe, recursion over
constructor parameters, and a second `Map` for singletons.

```java
interface PaymentProvider { String pay(BigDecimal amount); }

@Named("card")  class PaymentCard  implements PaymentProvider { ... }
@Named("swile") class PaymentSwile implements PaymentProvider { ... }

class CheckoutService {
    CheckoutService(Map<String, PaymentProvider> providers, Database database) { ... }
}

try (Container container = new Container()
        .config(props::getProperty)
        .bind(PaymentProvider.class, PaymentCard.class)
        .bind(PaymentProvider.class, PaymentSwile.class)
        .validate(CheckoutService.class)) {          // check the whole graph, create nothing

    CheckoutService checkout = container.get(CheckoutService.class);
    checkout.pay("card", new BigDecimal("42.50"));
}                                                     // close(): release what was created
```

`Database` and `CheckoutService` are not registered anywhere: they are concrete classes, so the container
builds them from their constructors.

Java 21+, no runtime dependencies, JPMS module `io.github.daboombastik.di`.
Two classes in package `io.github.daboombastik.di`: `Container`, used by `main`, and `Annotations`, used by
business code. `Annotations` holds the four annotations, `@Inject`, `@Named`, `@Value` and `@Env`:

```java
import io.github.daboombastik.di.Annotations.Named;
import io.github.daboombastik.di.Annotations.Value;
// or all four: import io.github.daboombastik.di.Annotations.*;
```

## Contents

- [API](#api)
- [Constructor parameters](#constructor-parameters)
- [Registration and lookup](#registration-and-lookup)
- [Scope](#scope)
- [Validation at startup](#validation-at-startup)
- [Closing](#closing)
- [Errors](#errors)
- [Modules (JPMS)](#modules-jpms)
- [What it does not do](#what-it-does-not-do)
- [Examples](#examples)
- [Build](#build)

## API

| Method | What it does |
|---|---|
| `bind(type, impl)`<br>`bind(type, impl, scope)` | "Whoever asks for `type` gets `impl`". The container calls `impl`'s constructor. If `impl` is `@Named("x")`, the binding is registered under that name. |
| `bind(type, factory)`<br>`bind(type, factory, scope)` | A hand-written recipe `Function<Container, T>` for classes the container cannot build itself: third-party ones, builders, etc. |
| `bind(name, type, factory)`<br>`bind(name, type, factory, scope)` | The same, named. A lambda has no class to carry `@Named`, so the name is an argument. |
| `register(type, instance)` | A ready-made object. Always this very object. The container never closes it. |
| `config(source)` | Where `@Value("${key}")` reads from: `props::getProperty`, `Map.of(...)::get`, ... Returns `null` for an unknown key. |
| `env(source)` | Where `@Env("NAME")` reads from. Default: `System::getenv`. Handy to replace in tests. |
| `get(type)` | The bean in its bound scope (`SINGLETON` by default). |
| `get(type, scope)` | The same, overriding the scope for this call. See [Scope](#scope). |
| `validate(roots...)` | Checks the graph without creating anything. See [Validation](#validation-at-startup). |
| `close()` | Releases created resources. See [Closing](#closing). |

Every registration method returns the `Container`, so calls chain.

## Constructor parameters

| Parameter | Value comes from | Created |
|---|---|---|
| `UserRepo repo` | the `UserRepo` bean | before the owner's constructor runs |
| `@Named("card") PaymentProvider p` | the implementation bound under `"card"` | before the constructor runs |
| `Supplier<UserRepo> repo` | a lambda `() -> get(UserRepo)` | on `repo.get()`, every time, respecting the scope |
| `@Named("card") Supplier<PaymentProvider> p` | the same, by name | on `p.get()` |
| `Map<String, PaymentProvider> all` | every **named** implementation, keyed by name | all at once |
| `Map<String, Supplier<DataSource>> all` | the same keys, suppliers as values | only the ones you `get()` |
| `@Value("8") int n` | a literal | — |
| `@Value("${db.poolSize}") int n` | `config` | — |
| `@Value("${db.timeout:PT5S}") Duration t` | `config`, or the text after the first `:` if the key is missing | — |
| `@Env("DB_USER") String user` | `env` (an environment variable) | — |

### Values: `@Value` and `@Env`

The string is converted to the parameter type:

| Type | Example |
|---|---|
| `String` | `jdbc:h2:mem:dev` |
| `int`, `Integer`, `long`, `Long`, `double`, `Double` | `8`, `2.5` |
| `boolean`, `Boolean` | exactly `true` or `false`; `ture` is an error, not a silent `false` as with `Boolean.parseBoolean` |
| `Duration` | ISO-8601: `PT10S`, `PT1M` |
| any `enum` | the constant name: `SAFE` |

Rules:
- A value type (`String`, a number, `boolean`, `Duration`, an enum) **without** `@Value` or `@Env` is an error.
  The container never tries to construct one.
- `@Value` or `@Env` on a bean (not a value type) is an error.
- A parameter takes at most one of `@Named`, `@Value`, `@Env`.
- `${...}` is recognised only when it is the whole string; there is no interpolation like `"jdbc:${host}/db"`.
- `@Env` has no default: a missing variable is an error.

## Registration and lookup

### Implicit registration

When nothing is registered for the requested type:
- an **unnamed concrete class** is built from its constructor, as a singleton;
- an **interface, abstract class or named key** is an error, `No binding for ...`.
  Which implementation is meant is decided by `bind`, not guessed by the container.

### Choosing a constructor

1. Exactly one constructor marked `@Inject`: that one. Several marked: an error.
2. Otherwise, a single constructor: that one.
3. Otherwise an error, `X has N constructors, mark the one to use with @Inject`.
   The container does not guess: the JVM does not guarantee the order of `getDeclaredConstructors()`.

So `@Inject` is only needed when a class has several constructors. Typical reasons for a second one: a convenience
constructor for manual use, or one for unit tests. Visibility does not matter on the classpath; see
[Modules](#modules-jpms) for the module path.

### One instance per implementation class

`bind(PaymentProvider.class, PaymentCard.class)` stores two entries:
- the **recipe and scope** under `PaymentCard`;
- an **alias** `(PaymentProvider, "card") -> PaymentCard`.

So all of these give **the same object**:

```java
container.get(PaymentCard.class)                   // by the implementation class
CheckoutService(@Named("card") PaymentProvider p)  // by interface and name
CheckoutService(Map<String, PaymentProvider> all)  // all.get("card")
```

Consequences:
- the scope belongs to the implementation class; if one class is bound to two interfaces with different scopes,
  the last `bind` wins;
- `register(type, obj)` is reachable by `type` (named after `@Named` on `obj`'s class, if any) and by `obj.getClass()`.

### Names

- A key's name is `@Named` on the implementation class (for `bind(type, impl)` and `register`),
  or the first argument of `bind(name, type, factory)`.
- Names are unique **per type**: `"test"` for `DataSource` and `"test"` for `PaymentProvider` do not clash.
- An unnamed (default) bean and named implementations of the same interface coexist:
  `get(PaymentProvider.class)` returns the unnamed one.

### `Map<String, X>`: choosing an implementation at runtime

```java
class CheckoutService {
    CheckoutService(Map<String, PaymentProvider> providers) { ... }

    String pay(String method, BigDecimal amount) {        // method comes from a request
        PaymentProvider p = providers.get(method);
        if (p == null) throw new IllegalArgumentException("Unknown payment method: " + method);
        return p.pay(amount);
    }
}
```

- The map holds only **named** beans of that type. An unnamed bean cannot be chosen by id.
- Order: beans bound with `bind(type, impl)` or `register` first, then named factories, each group in registration order.
- The map is unmodifiable, and empty if there are no named implementations.
- The key must be `String`. `@Named` on the `Map` parameter itself is an error.
- `Map<String, Supplier<X>>` is the lazy version: only what you `get()` is ever created. Use it for heavy resources,
  such as connection pools, when only one of several is needed.

> Spring does something similar for `@Autowired Map<String, T>`, but includes every bean, since every Spring bean
> has a name. Guice needs an explicit `MapBinder`, Dagger `@IntoMap`.

## Scope

| | `SINGLETON` (default) | `PROTOTYPE` |
|---|---|---|
| Returns | the shared instance, created on first request | a new instance on every request |
| Closed by | the container, in `close()` | whoever asked for it |

- The scope in `bind(..., scope)` is the class's **default**.
- The scope in `get(type, scope)` **overrides it for one call**: `SINGLETON` gives the shared instance
  (even for a class bound as `PROTOTYPE`), `PROTOTYPE` gives a new one and leaves the shared one alone.
- With `PROTOTYPE` only the requested object is new; its dependencies keep their own scopes.
- An object from `register(...)` is returned whatever scope is asked for.

## Validation at startup

```java
container.validate(CheckoutService.class);
```

Walks the same graph `get` would, **creating nothing**, and reports **every** problem at once:

```
Container$DependencyException: 4 problem(s) in the dependency graph:
  - No binding for UserRepo (required by App)
  - Missing config "db.poolSize" required by Db
  - Dependency cycle: A -> B -> C -> A
  - Ambiguous has 2 constructors, mark the one to use with @Inject
```

- Roots: every registered key plus the classes passed in. Concrete classes such as `CheckoutService` are usually not
  registered, so pass them explicitly.
- Checks: missing bindings, ambiguous constructors, cycles, missing or malformed `@Value` / `@Env` values,
  every member of `Map<String, X>`, every `Supplier<X>` target.
- **Blind spot:** dependencies inside a lambda factory `bind(type, c -> ...)`. That is code, not metadata,
  and reflection cannot see into it.

## Closing

`Container` is `AutoCloseable`, so `try-with-resources` works.

- Only `AutoCloseable` singletons **the container created** are closed.
- In reverse creation order: a dependency is always created before its dependents, so `CheckoutService` is closed
  before the `DataSource` it may still use.
- Not closed: objects from `register(...)` (the caller owns them) and instances obtained as `PROTOTYPE`.
- A failing `close()` does not stop the others: the first failure is the cause of the thrown `DependencyException`,
  the rest are suppressed.
- After `close()`, `get()` throws `IllegalStateException`. A second `close()` does nothing.

## Errors

Every resolution failure is an unchecked `Container.DependencyException` that says who needed what:

| Situation | Message |
|---|---|
| no binding for an interface | `No binding for UserRepo (required by UserService): it is not a concrete class, register it with bind(...)` |
| no named implementation | `No binding for @Named("express") PaymentProvider (required by Checkout): bind an implementation annotated with @Named("express")` |
| cycle | `Dependency cycle: A -> B -> C -> A` |
| several constructors | `Ambiguous has 2 constructors, mark the one to use with @Inject` |
| missing config key | `Missing config "db.poolSize" required by Db` |
| missing environment variable | `Missing environment variable "SWILE_TOKEN" required by PaymentSwile` |
| malformed value | `Config "db.poolSize"="eight" is not a valid int (required by Db)` |
| value type without annotation | `Parameter #1 (Integer) of UnannotatedValue needs @Value or @Env` |
| the constructor threw | `Constructor of X threw`, with the real exception as `getCause()` |
| constructor not accessible | `Cannot access the constructor of X: make it public, or open its package to module io.github.daboombastik.di` |

Cycles are not broken: `A -> B -> A` is treated as a design error.

## Modules (JPMS)

On the classpath nothing special is needed. If your application is a named module, the container must be allowed
to call your constructors by reflection:

```java
module com.example.shop {
    requires io.github.daboombastik.di;
    opens com.example.shop to io.github.daboombastik.di;   // for non-public constructors or non-exported packages
}
```

## What it does not do

- Thread safety: configure and use the container from one thread.
- Field or setter injection: constructors only.
- Generics other than `Supplier<X>`, `Map<String, X>` and `Map<String, Supplier<X>>` (no `List<X>`).
- Proxies, AOP, interceptors.
- Classpath scanning: anything that is not a concrete class is registered with `bind` or `register`.
- `@PostConstruct` / `@PreDestroy`: initialise in the constructor, release through `AutoCloseable`.

## Examples

Each example is a small shop application with three `DataSource`s (dev, test, prod) and three payment systems
(`PaymentCard`, `PaymentSwile`, `PaymentTest`). Run `./run.sh` in an example's folder; switch the profile with
`JAVA_OPTS=-Dapp.profile=prod ./run.sh`.

| Folder | Shows |
|---|---|
| [`examples/di-app`](examples/di-app) | the basics: named factories, `@Named` on classes, `Map<String, X>`, `@Value`, `@Env`, `validate`, `close`. Opens all three pools |
| [`examples/di-app-lazy`](examples/di-app-lazy) | the same, but `Database` takes `Map<String, Supplier<DataSource>>`: only the active profile's pool is opened |
| [`examples/di-app-inject`](examples/di-app-inject) | `@Inject` on classes with two constructors (a convenience one and one for tests), and the error without it |

The tests in [`ContainerTest`](src/test/java/io/github/daboombastik/di/ContainerTest.java) are meant to be read
top to bottom too: each `stepN` adds one idea.

## Build

```bash
mvn verify
```

To use it from another project, install it locally (`mvn install`) and add:

```xml
<dependency>
  <groupId>io.github.daboombastik</groupId>
  <artifactId>di-container</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

## License

[Apache License 2.0](LICENSE)
