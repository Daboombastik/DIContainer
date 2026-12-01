package io.github.daboombastik.di;

import io.github.daboombastik.di.Annotations.Env;
import io.github.daboombastik.di.Annotations.Inject;
import io.github.daboombastik.di.Annotations.Named;
import io.github.daboombastik.di.Annotations.Value;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedCollection;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A minimal dependency-injection container, written to show there is no magic.
 * <p>
 * The whole idea in three steps:
 * <ol>
 *   <li><b>Registry.</b> A map from "type + optional name" to a recipe that produces it.
 *       {@link #bind} and {@link #register} fill it explicitly.</li>
 *   <li><b>Autowiring.</b> If there is no recipe for a concrete class, the container makes
 *       one: take its constructor, look at the parameter types, recursively {@link #get}
 *       each of them, call the constructor. That recursion is the whole of "autowiring".</li>
 *   <li><b>Scope.</b> A singleton is just "remember the result in a second map
 *       and return it next time".</li>
 * </ol>
 * One instance per implementation class: {@code bind(PaymentProvider.class, ExpressPayments.class)}
 * stores the recipe under {@code ExpressPayments} and an alias {@code PaymentProvider -> ExpressPayments}, so
 * {@code get(ExpressPayments.class)} and an injected {@code PaymentProvider} are the same object.
 * <p>
 * What a constructor parameter can be:
 * <pre>
 *   UserRepo repo                          another bean
 *   {@literal @}Named("express") PaymentProvider p   the implementation whose class is {@literal @}Named("express")
 *   Map&lt;String, PaymentProvider&gt; all       every named implementation, by name (choose at runtime)
 *   Map&lt;String, Supplier&lt;DataSource&gt;&gt; all  the same, but only the one you get() is ever created
 *   Supplier&lt;UserRepo&gt; repo                a bean created on first get(), scope respected on every call
 *   {@literal @}Value("8") int / {@literal @}Value("${db.poolSize:8}") int   a literal / a config value
 *   {@literal @}Env("DB_URL") String url             an environment variable
 * </pre>
 * Plus cycle detection, {@link #validate} (check the whole graph without creating anything)
 * and {@link #close()} (close what the container created, dependents first).
 * <p>
 * Own annotations: {@link Inject}, {@link Named}, {@link Value}, {@link Env}.
 * Deliberately not thread-safe and without field injection or proxies, to keep the core visible.
 */
public final class Container implements AutoCloseable {

    public enum Scope {
        /** The shared instance, created on first request and kept until {@link #close()}. */
        SINGLETON,
        /** A new instance on every request. The caller owns it, {@link #close()} ignores it. */
        PROTOTYPE
    }

    /** Thrown for anything the container cannot resolve. Unchecked, like in Spring/Guice. */
    public static final class DependencyException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        DependencyException(String message) {
            super(message);
        }

        DependencyException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** What the registry is keyed by. {@code name} is null for the default (unnamed) bean. */
    private record Key(Class<?> type, String name) {
        @Override
        public String toString() {
            return (name == null ? "" : "@Named(\"" + name + "\") ") + type.getSimpleName();
        }
    }

    /**
     * How to make an instance (given the container, to fetch its dependencies) and its default scope.
     * {@code impl} is the class whose constructor the factory calls, or {@code null} when the factory
     * is a hand-written lambda: its dependencies are hidden in code, so {@link #validate} cannot see them.
     */
    private record Binding(Function<Container, ?> factory, Scope scope, Class<?> impl) {
    }

    /** What a constructor parameter asks for. Shared by {@link #get} (to build) and {@link #validate} (to check). */
    private sealed interface Dependency {
    }

    /** {@code UserRepo repo}: another bean, created before the owner's constructor runs. */
    private record Bean(Key key) implements Dependency {
    }

    /** {@code Supplier<UserRepo> repo}: another bean, created when (and each time) {@code get()} is called. */
    private record LazyBean(Key key) implements Dependency {
    }

    /**
     * {@code Map<String, PaymentProvider> all}: every named bean of that type, by name, all created now.
     * {@code Map<String, Supplier<DataSource>> all} ({@code lazy}): the same names, but each bean is
     * created only when its supplier is called — the rest are never created at all.
     */
    private record NamedBean(Class<?> type, boolean lazy) implements Dependency {
    }

    /** {@code @Value} or {@code @Env}: a string from somewhere, converted to {@code type}. */
    private record ConfigurableBean(Origin origin, String name, String fallback, Class<?> type) implements Dependency {
    }

    private enum Origin { LITERAL, CONFIG, ENV }

    /** How a string becomes a typed value. Enums are handled separately. */
    private static final Map<Class<?>, Function<String, ?>> CONVERTERS = Map.ofEntries(
            Map.entry(String.class, s -> s),
            Map.entry(int.class, Integer::valueOf),
            Map.entry(Integer.class, Integer::valueOf),
            Map.entry(long.class, Long::valueOf),
            Map.entry(Long.class, Long::valueOf),
            Map.entry(double.class, Double::valueOf),
            Map.entry(Double.class, Double::valueOf),
            Map.entry(boolean.class, Container::strictBoolean),
            Map.entry(Boolean.class, Container::strictBoolean),
            Map.entry(Duration.class, Duration::parse));

    // 1. Registry: key -> recipe. Linked, so Map<String, X> keeps registration order.
    private final Map<Key, Binding> bindings = new LinkedHashMap<>();

    // Interface -> implementation: (PaymentProvider, "express") -> (ExpressPayments). get() follows it first.
    private final Map<Key, Key> aliases = new LinkedHashMap<>();

    // 3. Scope: key -> the shared instance.
    private final Map<Key, Object> singletons = new HashMap<>();

    // Singletons this container built, in creation order (dependencies come first). Used by close().
    private final List<Object> created = new ArrayList<>();

    // Cycle detection: keys under construction right now, in order (for error messages).
    private final LinkedHashSet<Key> inProgress = new LinkedHashSet<>();

    private Function<String, String> config = key -> null;
    private Function<String, String> env = System::getenv;

    private boolean closed;

    /** An empty container: nothing registered, config returns nothing, env is {@code System::getenv}. */
    public Container() {
    }

    // ---------------------------------------------------------------- registration

    /**
     * "When someone asks for {@code type}, give them {@code impl}".
     * The recipe and its default {@code scope} belong to {@code impl}; {@code type} is only an alias for it,
     * under the name from {@code @Named} on {@code impl}, if any.
     */
    public <T> Container bind(Class<T> type, Class<? extends T> impl, Scope scope) {
        Key implKey = new Key(impl, null);
        put(implKey, new Binding(c -> c.construct(impl), scope, impl));
        alias(new Key(type, nameOf(impl)), implKey);
        return this;
    }

    public <T> Container bind(Class<T> type, Class<? extends T> impl) {
        return bind(type, impl, Scope.SINGLETON);
    }

    /** Hand-written recipe, for classes the container cannot build itself (third-party, needs a builder...). */
    public <T> Container bind(Class<T> type, Function<Container, ? extends T> factory, Scope scope) {
        put(new Key(type, null), new Binding(factory, scope, null));
        return this;
    }

    public <T> Container bind(Class<T> type, Function<Container, ? extends T> factory) {
        return bind(type, factory, Scope.SINGLETON);
    }

    /** A named hand-written recipe: a lambda has no class to carry {@code @Named}, so the name is passed here. */
    public <T> Container bind(String name, Class<T> type, Function<Container, ? extends T> factory, Scope scope) {
        put(new Key(type, Objects.requireNonNull(name)), new Binding(factory, scope, null));
        return this;
    }

    public <T> Container bind(String name, Class<T> type, Function<Container, ? extends T> factory) {
        return bind(name, type, factory, Scope.SINGLETON);
    }

    /**
     * A ready-made object (Clock, DataSource...). Reachable by {@code type} (named if its class is
     * {@code @Named}) and by its own class. Always this very object, whatever scope is asked for.
     * The caller created it, so the caller closes it: {@link #close()} leaves it alone.
     */
    public <T> Container register(Class<T> type, T instance) {
        Key implKey = new Key(instance.getClass(), null);
        singletons.put(implKey, instance);
        put(implKey, new Binding(c -> instance, Scope.SINGLETON, null));
        alias(new Key(type, nameOf(instance.getClass())), implKey);
        return this;
    }

    /** A recipe registered directly under {@code key} replaces an alias that used to stand there. */
    private void put(Key key, Binding binding) {
        aliases.remove(key);
        bindings.put(key, binding);
    }

    private void alias(Key from, Key to) {
        if (!from.equals(to)) {   // bind(Ticket.class, Ticket.class): the recipe itself is enough
            aliases.put(from, to);
        }
    }

    /**
     * Where {@code @Value("${key}")} looks values up: {@code config(Map.of(...)::get)}, {@code config(props::getProperty)}.
     * The source returns {@code null} for an unknown key.
     */
    public Container config(Function<String, String> source) {
        this.config = source;
        return this;
    }

    /** Where {@code @Env("NAME")} looks values up. Default: {@code System::getenv}. */
    public Container env(Function<String, String> source) {
        this.env = source;
        return this;
    }

    private static String nameOf(Class<?> impl) {
        Named named = impl.getAnnotation(Named.class);
        return named == null ? null : named.value();
    }

    // ---------------------------------------------------------------- resolution

    /** The bean for {@code type}, in the scope it was bound with (SINGLETON unless said otherwise). */
    public <T> T get(Class<T> type) {
        return type.cast(get(new Key(type, null), null));
    }

    /**
     * The bean for {@code type} in the given scope, overriding the bound one for this call:
     * SINGLETON — the shared instance; PROTOTYPE — a new one (its dependencies keep their own scopes).
     */
    public <T> T get(Class<T> type, Scope scope) {
        return type.cast(get(new Key(type, null), Objects.requireNonNull(scope)));
    }

    /** @param override scope requested by the caller, or null for the recipe's own. */
    private Object get(Key key, Scope override) {
        if (closed) {
            throw new IllegalStateException("Container is closed");
        }

        key = aliases.getOrDefault(key, key);   // PaymentProvider -> ExpressPayments
        Binding binding = bindings.get(key);
        if (binding == null) {
            binding = implicitBinding(key);
            bindings.put(key, binding);
        }
        Scope scope = override != null ? override : binding.scope();

        if (scope == Scope.SINGLETON && singletons.containsKey(key)) {
            return singletons.get(key);
        }

        if (!inProgress.add(key)) {
            throw new DependencyException("Dependency cycle: " + cyclePath(inProgress, key));
        }
        try {
            Object instance = binding.factory().apply(this);
            if (scope == Scope.SINGLETON) {
                singletons.put(key, instance);
                created.add(instance);
            }
            return instance;
        } finally {
            inProgress.remove(key);
        }
    }

    /**
     * No explicit recipe: an unnamed concrete class can be built from its constructor.
     * Interfaces and named beans cannot: which implementation is meant is exactly what bind(...) says.
     */
    private Binding implicitBinding(Key key) {
        if (!isConstructible(key)) {
            throw new DependencyException(noBinding(key, inProgress));
        }
        return new Binding(c -> c.construct(key.type()), Scope.SINGLETON, key.type());
    }

    private static boolean isConstructible(Key key) {
        return key.name() == null && isConcrete(key.type());
    }

    /** All named keys of {@code type}: class bindings (aliases) first, then named factories. */
    private List<Key> namedKeysOf(Class<?> type) {
        return Stream.concat(aliases.keySet().stream(), bindings.keySet().stream())
                .filter(k -> k.type() == type && k.name() != null)
                .toList();
    }

    // ---------------------------------------------------------------- 2. autowiring

    /** Reflection part: pick a constructor, resolve each parameter, invoke. */
    private <T> T construct(Class<T> impl) {
        Constructor<?> constructor = pickConstructor(impl);

        Parameter[] parameters = constructor.getParameters();
        Object[] args = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            args[i] = resolve(dependencyOf(parameters[i], i, impl), impl);
        }

        // Non-public constructors need this. It fails (returns false) for a class in a named module
        // whose package is not opened to this one; newInstance then reports IllegalAccessException.
        constructor.trySetAccessible();
        try {
            return impl.cast(constructor.newInstance(args));
        } catch (InvocationTargetException e) {
            // The constructor itself threw: report the real exception, not the reflection wrapper.
            throw new DependencyException("Constructor of " + impl.getName() + " threw", e.getCause());
        } catch (IllegalAccessException e) {
            throw new DependencyException("Cannot access the constructor of " + impl.getName()
                    + ": make it public, or open its package to module io.github.daboombastik.di", e);
        } catch (ReflectiveOperationException e) {
            throw new DependencyException("Cannot instantiate " + impl.getName(), e);
        }
    }

    private Object resolve(Dependency dependency, Class<?> owner) {
        return switch (dependency) {
            case Bean(Key key) -> get(key, null);   // <- the recursion
            case LazyBean(Key key) -> (Supplier<Object>) () -> get(key, null);   // <- the same, postponed
            case NamedBean(Class<?> type, boolean lazy) -> {
                Map<String, Object> all = new LinkedHashMap<>();
                for (Key key : namedKeysOf(type)) {
                    all.put(key.name(), lazy ? (Supplier<Object>) () -> get(key, null) : get(key, null));
                }
                yield Collections.unmodifiableMap(all);
            }
            case ConfigurableBean value -> configurableValue(value, owner);
        };
    }

    /** Reads the parameter's annotations and type, and decides where its value comes from. */
    private static Dependency dependencyOf(Parameter parameter, int index, Class<?> owner) {
        Class<?> type = parameter.getType();
        String where = "parameter #" + index + " (" + type.getSimpleName() + ") of " + owner.getSimpleName();

        Named named = parameter.getAnnotation(Named.class);
        Value value = parameter.getAnnotation(Value.class);
        Env env = parameter.getAnnotation(Env.class);
        if (Arrays.stream(new Annotation[]{named, value, env}).filter(Objects::nonNull).count() > 1) {
            throw new DependencyException(capitalize(where) + ": use only one of @Named, @Value, @Env");
        }

        if (value != null || env != null) {
            if (!isValueType(type)) {
                throw new DependencyException(capitalize(where)
                        + ": @Value/@Env work only for String, numbers, boolean, Duration and enums");
            }
            return env != null ? new ConfigurableBean(Origin.ENV, env.value(), null, type) : parseValue(value.value(), type);
        }
        if (isValueType(type)) {
            throw new DependencyException(capitalize(where) + " needs @Value or @Env");
        }

        String name = named == null ? null : named.value();
        // Erasure: getType() is just Supplier / Map. The type arguments live only in the generic signature.
        Type[] typeArgs = parameter.getParameterizedType() instanceof ParameterizedType p
                ? p.getActualTypeArguments() : new Type[0];

        if (type == Supplier.class) {
            if (typeArgs.length == 1 && typeArgs[0] instanceof Class<?> target) {
                return new LazyBean(new Key(target, name));
            }
            throw new DependencyException("Supplier " + where + " must be Supplier<SomeClass>");
        }
        if (type == Map.class) {
            if (name == null && typeArgs.length == 2 && typeArgs[0] == String.class) {
                if (typeArgs[1] instanceof Class<?> target) {
                    return new NamedBean(target, false);
                }
                if (typeArgs[1] instanceof ParameterizedType supplier && supplier.getRawType() == Supplier.class
                        && supplier.getActualTypeArguments()[0] instanceof Class<?> target) {
                    return new NamedBean(target, true);
                }
            }
            throw new DependencyException("Map " + where
                    + " must be Map<String, SomeClass> or Map<String, Supplier<SomeClass>> without @Named");
        }
        return new Bean(new Key(type, name));
    }

    /** {@code "8"} -> literal; {@code "${key}"} -> config; {@code "${key:8}"} -> config with a default. */
    private static ConfigurableBean parseValue(String expression, Class<?> type) {
        if (expression.startsWith("${") && expression.endsWith("}")) {
            String inner = expression.substring(2, expression.length() - 1);
            int colon = inner.indexOf(':');
            return colon < 0
                    ? new ConfigurableBean(Origin.CONFIG, inner, null, type)
                    : new ConfigurableBean(Origin.CONFIG, inner.substring(0, colon), inner.substring(colon + 1), type);
        }
        return new ConfigurableBean(Origin.LITERAL, expression, null, type);
    }

    /** Rules: the one marked {@link Inject}; otherwise the only constructor there is; otherwise ambiguous. */
    private static Constructor<?> pickConstructor(Class<?> impl) {
        Constructor<?>[] all = impl.getDeclaredConstructors();

        List<Constructor<?>> marked = new ArrayList<>();
        for (Constructor<?> c : all) {
            if (c.isAnnotationPresent(Inject.class)) {
                marked.add(c);
            }
        }
        if (marked.size() == 1) {
            return marked.getFirst();
        }
        if (marked.size() > 1) {
            throw new DependencyException(impl.getName() + " has several @Inject constructors");
        }
        if (all.length == 1) {
            return all[0];
        }
        throw new DependencyException(impl.getName() + " has " + all.length
                + " constructors, mark the one to use with @Inject");
    }

    private static boolean isConcrete(Class<?> type) {
        return !type.isInterface() && !Modifier.isAbstract(type.getModifiers())
                && !type.isPrimitive() && !type.isArray();
    }

    // ---------------------------------------------------------------- values

    private static boolean isValueType(Class<?> type) {
        return CONVERTERS.containsKey(type) || type.isEnum();
    }

    private Object configurableValue(ConfigurableBean s, Class<?> owner) {
        String source = switch (s.origin()) {
            case LITERAL -> "@Value(\"" + s.name() + "\")";
            case CONFIG -> "Config \"" + s.name() + "\"";
            case ENV -> "Environment variable \"" + s.name() + "\"";
        };
        String raw = switch (s.origin()) {
            case LITERAL -> s.name();
            case CONFIG -> config.apply(s.name());
            case ENV -> env.apply(s.name());
        };
        if (raw == null) {
            raw = s.fallback();
        }
        if (raw == null) {
            throw new DependencyException("Missing " + source.substring(0, 1).toLowerCase() + source.substring(1)
                    + " required by " + owner.getSimpleName());
        }
        try {
            return s.type().isEnum() ? enumValue(s.type(), raw) : CONVERTERS.get(s.type()).apply(raw);
        } catch (RuntimeException e) {
            String shown = s.origin() == Origin.LITERAL ? source : source + "=\"" + raw + "\"";
            throw new DependencyException(shown + " is not a valid " + s.type().getSimpleName()
                    + " (required by " + owner.getSimpleName() + ")", e);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumValue(Class<?> type, String raw) {
        return Enum.valueOf((Class<? extends Enum>) type, raw);
    }

    /** {@code Boolean.parseBoolean("ture")} silently returns false; a typo should fail instead. */
    private static Boolean strictBoolean(String raw) {
        return switch (raw) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("expected true or false");
        };
    }

    // ---------------------------------------------------------------- startup validation

    /**
     * Checks the graph without creating anything, like CDI does in {@code SeContainerInitializer.initialize()}.
     * <p>
     * Starts from every registered key plus the given {@code roots} (concrete classes such as
     * {@code UserService} are usually not registered, so the container cannot guess them),
     * follows constructor parameters exactly as {@link #get} would, and collects all problems:
     * missing bindings, ambiguous constructors, cycles, missing or malformed values.
     * <p>
     * Blind spot: a {@code bind(type, lambda)} factory is opaque code, its dependencies are not checked.
     *
     * @throws DependencyException listing every problem found
     */
    public Container validate(Class<?>... roots) {
        GraphCheck check = new GraphCheck();
        check.run(new ArrayList<>(bindings.keySet()));
        check.run(Arrays.stream(roots).map(r -> new Key(r, null)).toList());
        if (!check.problems.isEmpty()) {
            throw new DependencyException(check.problems.size() + " problem(s) in the dependency graph:\n  - "
                    + String.join("\n  - ", check.problems));
        }
        return this;
    }

    /** Depth-first walk over the graph; the same steps as get()/construct(), but records instead of building. */
    private final class GraphCheck {
        final Set<String> problems = new LinkedHashSet<>();
        private final Set<Key> done = new HashSet<>();
        private final LinkedHashSet<Key> path = new LinkedHashSet<>();
        // Supplier<X> targets: checked as separate roots, since X is not needed to build the owner.
        private final Deque<Key> deferred = new ArrayDeque<>();

        void run(List<Key> roots) {
            deferred.addAll(roots);
            while (!deferred.isEmpty()) {
                visit(deferred.poll());
            }
        }

        private void visit(Key key) {
            key = aliases.getOrDefault(key, key);   // same first step as get()
            if (done.contains(key)) {
                return;
            }
            if (path.contains(key)) {
                problems.add("Dependency cycle: " + cyclePath(path, key));
                return;
            }

            Binding binding = bindings.get(key);
            if (binding == null && !isConstructible(key)) {
                problems.add(noBinding(key, path));
            } else {
                Class<?> impl = binding != null ? binding.impl() : key.type();
                if (impl != null) {   // null: hand-written factory or ready instance, nothing to inspect
                    path.add(key);
                    try {
                        inspect(impl);
                    } finally {
                        path.remove(key);
                    }
                }
            }
            done.add(key);
        }

        private void inspect(Class<?> impl) {
            if (!isConcrete(impl)) {
                problems.add(impl.getName() + " is bound as an implementation but is not a concrete class");
                return;
            }
            Parameter[] parameters;
            try {
                parameters = pickConstructor(impl).getParameters();
            } catch (DependencyException e) {
                problems.add(e.getMessage());
                return;
            }
            for (int i = 0; i < parameters.length; i++) {
                try {
                    switch (dependencyOf(parameters[i], i, impl)) {
                        case Bean(Key key) -> visit(key);
                        case LazyBean(Key key) -> deferred.add(key);
                        case NamedBean(Class<?> type, boolean lazy) ->
                                namedKeysOf(type).forEach(lazy ? deferred::add : this::visit);
                        case ConfigurableBean value -> configurableValue(value, impl);
                    }
                } catch (DependencyException e) {
                    problems.add(e.getMessage());
                }
            }
        }
    }

    // ---------------------------------------------------------------- shutdown

    /**
     * Closes every {@link AutoCloseable} singleton this container created, in reverse creation order:
     * a dependency is always created before its dependents, so it is closed after them
     * (UserService first, then the DataSource it may still use while closing).
     * One failure does not stop the rest; all failures are reported together at the end.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;

        DependencyException failure = null;
        for (Object instance : created.reversed()) {
            if (instance instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    if (failure == null) {
                        failure = new DependencyException("Failed to close " + instance.getClass().getName(), e);
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
        }
        created.clear();
        singletons.clear();
        if (failure != null) {
            throw failure;
        }
    }

    // ---------------------------------------------------------------- error messages

    private static String cyclePath(SequencedCollection<Key> path, Key repeated) {
        List<Key> chain = new ArrayList<>(path);
        List<Key> loop = chain.subList(chain.indexOf(repeated), chain.size());
        return loop.stream().map(Key::toString).collect(Collectors.joining(" -> ")) + " -> " + repeated;
    }

    private static String noBinding(Key key, SequencedCollection<Key> path) {
        String requestedBy = path.isEmpty() ? "" : " (required by "
                + path.stream().map(Key::toString).collect(Collectors.joining(" -> ")) + ")";
        String hint = key.name() != null
                ? "bind an implementation annotated with @Named(\"" + key.name() + "\")"
                : "it is not a concrete class, register it with bind(...)";
        return "No binding for " + key + requestedBy + ": " + hint;
    }

    private static String capitalize(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
