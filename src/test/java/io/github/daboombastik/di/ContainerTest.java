package io.github.daboombastik.di;

import io.github.daboombastik.di.Annotations.Env;
import io.github.daboombastik.di.Annotations.Inject;
import io.github.daboombastik.di.Annotations.Named;
import io.github.daboombastik.di.Annotations.Value;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Read top to bottom: each test adds one idea on top of the previous one.
 */
class ContainerTest {

    // ---- a tiny "application" to wire ------------------------------------------

    interface UserRepo {
        String find(int id);
    }

    static class InMemoryUserRepo implements UserRepo {
        private final Map<Integer, String> users = new HashMap<>(Map.of(1, "alice"));

        public String find(int id) {
            return users.get(id);
        }
    }

    static class Greeter {
        private final Clock clock;

        Greeter(Clock clock) {
            this.clock = clock;
        }

        String greet(String name) {
            return "Hello, " + name + " at " + clock.instant();
        }
    }

    static class UserService {
        final UserRepo repo;
        final Greeter greeter;

        UserService(UserRepo repo, Greeter greeter) {
            this.repo = repo;
            this.greeter = greeter;
        }

        String greetUser(int id) {
            return greeter.greet(repo.find(id));
        }
    }

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    // ---- step 0: no container at all -------------------------------------------

    @Test
    void step0_manualWiring_isWhatTheContainerAutomates() {
        UserService service = new UserService(new InMemoryUserRepo(), new Greeter(FIXED));

        assertEquals("Hello, alice at 2026-01-01T00:00:00Z", service.greetUser(1));
    }

    // ---- step 1: registry of hand-written factories ----------------------------

    @Test
    void step1_explicitFactories_noReflection() {
        Container c = new Container()
                .bind(Clock.class, x -> FIXED)
                .bind(UserRepo.class, x -> new InMemoryUserRepo())
                .bind(Greeter.class, x -> new Greeter(x.get(Clock.class)))
                .bind(UserService.class, x -> new UserService(x.get(UserRepo.class), x.get(Greeter.class)));

        assertEquals("Hello, alice at 2026-01-01T00:00:00Z", c.get(UserService.class).greetUser(1));
    }

    // ---- step 2: autowiring via constructor reflection -------------------------

    @Test
    void step2_concreteClassesAreBuiltFromTheirConstructors() {
        Container c = new Container()
                .register(Clock.class, FIXED)
                .bind(UserRepo.class, InMemoryUserRepo.class);
        // Greeter and UserService are never registered: the container reads their constructors.

        assertEquals("Hello, alice at 2026-01-01T00:00:00Z", c.get(UserService.class).greetUser(1));
    }

    @Test
    void step2_interfaceWithoutBinding_explainsWhoNeededIt() {
        Container c = new Container().register(Clock.class, FIXED);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(UserService.class));
        assertEquals("No binding for UserRepo (required by UserService):"
                + " it is not a concrete class, register it with bind(...)", e.getMessage());
    }

    // ---- step 3: scopes ---------------------------------------------------------

    @Test
    void step3_singletonByDefault_sameInstanceEverywhere() {
        Container c = new Container()
                .register(Clock.class, FIXED)
                .bind(UserRepo.class, InMemoryUserRepo.class);

        UserService a = c.get(UserService.class);
        UserService b = c.get(UserService.class);

        assertSame(a, b);
        assertSame(a.greeter, c.get(Greeter.class));
    }

    @Test
    void step3_prototype_newInstanceEachTime() {
        Container c = new Container()
                .bind(UserRepo.class, InMemoryUserRepo.class, Container.Scope.PROTOTYPE);

        assertNotSame(c.get(UserRepo.class), c.get(UserRepo.class));
    }

    @Test
    void step3_scopeInGet_overridesForOneCall() {
        Container c = new Container().register(Clock.class, FIXED);

        Greeter shared = c.get(Greeter.class);                                  // default: SINGLETON
        Greeter fresh = c.get(Greeter.class, Container.Scope.PROTOTYPE);       // a new one, just this time

        assertNotSame(shared, fresh);
        assertSame(shared, c.get(Greeter.class), "the shared instance is untouched");
        assertSame(shared, c.get(Greeter.class, Container.Scope.SINGLETON));
    }

    @Test
    void step3_singletonInGet_givesTheSharedInstanceOfAPrototype() {
        Container c = new Container()
                .bind(UserRepo.class, InMemoryUserRepo.class, Container.Scope.PROTOTYPE);

        assertSame(c.get(UserRepo.class, Container.Scope.SINGLETON), c.get(UserRepo.class, Container.Scope.SINGLETON));
        assertNotSame(c.get(UserRepo.class), c.get(UserRepo.class), "the default stays PROTOTYPE");
    }

    @Test
    void step3_prototypeDependenciesKeepTheirOwnScope() {
        Container c = new Container().register(Clock.class, FIXED).bind(UserRepo.class, InMemoryUserRepo.class);

        UserService a = c.get(UserService.class, Container.Scope.PROTOTYPE);
        UserService b = c.get(UserService.class, Container.Scope.PROTOTYPE);

        assertNotSame(a, b);
        assertSame(a.repo, b.repo, "only the requested object is new, not the whole graph");
    }

    static class Left {
        final Greeter greeter;

        Left(Greeter greeter) {
            this.greeter = greeter;
        }
    }

    static class Right {
        final Greeter greeter;

        Right(Greeter greeter) {
            this.greeter = greeter;
        }
    }

    static class Top {
        final Left left;
        final Right right;

        Top(Left left, Right right) {
            this.left = left;
            this.right = right;
        }
    }

    @Test
    void step3_diamond_sharedDependencyIsBuiltOnce() {
        Container c = new Container().register(Clock.class, FIXED);

        Top top = c.get(Top.class);

        assertSame(top.left.greeter, top.right.greeter);
    }

    // ---- step 4: cycles ---------------------------------------------------------

    static class A {
        A(B b) {
        }
    }

    static class B {
        B(C c) {
        }
    }

    static class C {
        C(A a) {
        }
    }

    @Test
    void step4_cycleIsReportedWithThePath() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(A.class));

        assertEquals("Dependency cycle: A -> B -> C -> A", e.getMessage());
    }

    // ---- step 5: choosing a constructor ---------------------------------------

    static class TwoConstructors {
        final String how;

        TwoConstructors() {
            this.how = "default";
        }

        @Inject
        TwoConstructors(Greeter greeter) {
            this.how = "injected";
        }
    }

    static class Ambiguous {
        Ambiguous() {
        }

        Ambiguous(Greeter greeter) {
        }
    }

    @Test
    void step5_injectAnnotationPicksTheConstructor() {
        Container c = new Container().register(Clock.class, FIXED);

        assertEquals("injected", c.get(TwoConstructors.class).how);
    }

    @Test
    void step5_severalConstructorsWithoutInject_isAnError() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(Ambiguous.class));

        assertTrue(e.getMessage().contains("mark the one to use with @Inject"), e.getMessage());
    }

    // ---- step 6: values: @Value and @Env ----------------------------------------

    enum Mode { FAST, SAFE }

    static class Db {
        final String url;
        final int poolSize;
        final Duration timeout;
        final Mode mode;
        final String user;
        final int retries;

        Db(@Value("${db.url}") String url,
           @Value("${db.poolSize}") int poolSize,
           @Value("${db.timeout:PT5S}") Duration timeout,
           @Value("SAFE") Mode mode,
           @Env("DB_USER") String user,
           @Value("3") int retries) {
            this.url = url;
            this.poolSize = poolSize;
            this.timeout = timeout;
            this.mode = mode;
            this.user = user;
            this.retries = retries;
        }
    }

    private static final Map<String, String> DB_CONFIG = Map.of(
            "db.url", "jdbc:h2:mem:test",
            "db.poolSize", "8");

    private static final Map<String, String> ENV = Map.of("DB_USER", "app");

    private static Map<String, String> configWith(String key, String value) {
        Map<String, String> config = new HashMap<>(DB_CONFIG);
        if (value == null) {
            config.remove(key);
        } else {
            config.put(key, value);
        }
        return config;
    }

    @Test
    void step6_literalsConfigDefaultsAndEnv() {
        Db db = new Container().config(DB_CONFIG::get).env(ENV::get).get(Db.class);

        assertEquals("jdbc:h2:mem:test", db.url);           // ${db.url}
        assertEquals(8, db.poolSize);                       // ${db.poolSize}, converted to int
        assertEquals(Duration.ofSeconds(5), db.timeout);    // ${db.timeout:PT5S}, key missing -> default
        assertEquals(Mode.SAFE, db.mode);                   // literal, converted to enum
        assertEquals("app", db.user);                       // @Env
        assertEquals(3, db.retries);                        // literal
    }

    @Test
    void step6_configWinsOverDefault() {
        Db db = new Container().config(configWith("db.timeout", "PT1M")::get).env(ENV::get).get(Db.class);

        assertEquals(Duration.ofMinutes(1), db.timeout);
    }

    @Test
    void step6_missingConfigKey_isReported() {
        Container c = new Container().config(configWith("db.poolSize", null)::get).env(ENV::get);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(Db.class));
        assertEquals("Missing config \"db.poolSize\" required by Db", e.getMessage());
    }

    @Test
    void step6_missingEnvVariable_isReported() {
        Container c = new Container().config(DB_CONFIG::get).env(name -> null);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(Db.class));
        assertEquals("Missing environment variable \"DB_USER\" required by Db", e.getMessage());
    }

    @Test
    void step6_badValue_namesKeyAndValue() {
        Container c = new Container().config(configWith("db.poolSize", "eight")::get).env(ENV::get);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(Db.class));
        assertEquals("Config \"db.poolSize\"=\"eight\" is not a valid int (required by Db)", e.getMessage());
        assertInstanceOf(NumberFormatException.class, e.getCause());
    }

    static class BadLiteral {
        BadLiteral(@Value("ten") int n) {
        }
    }

    @Test
    void step6_badLiteral_isReported() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(BadLiteral.class));

        assertEquals("@Value(\"ten\") is not a valid int (required by BadLiteral)", e.getMessage());
    }

    static class Flag {
        Flag(@Value("${feature.on}") boolean on) {
        }
    }

    @Test
    void step6_booleanTypo_failsInsteadOfSilentFalse() {
        Container c = new Container().config(Map.of("feature.on", "ture")::get);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(Flag.class));
        assertTrue(e.getMessage().contains("\"feature.on\"=\"ture\""), e.getMessage());
    }

    static class UnannotatedValue {
        UnannotatedValue(Greeter greeter, Integer timeout) {
        }
    }

    @Test
    void step6_valueTypeWithoutAnnotation_isAnError() {
        Container c = new Container().register(Clock.class, FIXED);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(UnannotatedValue.class));
        assertEquals("Parameter #1 (Integer) of UnannotatedValue needs @Value or @Env", e.getMessage());
    }

    static class ValueOnBean {
        ValueOnBean(@Value("x") Greeter greeter) {
        }
    }

    static class TwoAnnotations {
        TwoAnnotations(@Value("1") @Env("N") int n) {
        }
    }

    @Test
    void step6_misusedAnnotations_areErrors() {
        var onBean = assertThrows(Container.DependencyException.class, () -> new Container().get(ValueOnBean.class));
        assertTrue(onBean.getMessage().contains("@Value/@Env work only for"), onBean.getMessage());

        var two = assertThrows(Container.DependencyException.class, () -> new Container().get(TwoAnnotations.class));
        assertTrue(two.getMessage().contains("use only one of @Named, @Value, @Env"), two.getMessage());
    }

    // ---- step 7: close -----------------------------------------------------------

    /** Shared log the closeables write to; passed in via register(...). */
    static class CloseLog {
        final List<String> entries = new ArrayList<>();
    }

    static class Pool implements AutoCloseable {
        private final CloseLog log;

        Pool(CloseLog log) {
            this.log = log;
        }

        public void close() {
            log.entries.add("Pool");
        }
    }

    static class Repository implements AutoCloseable {
        private final CloseLog log;

        Repository(Pool pool, CloseLog log) {
            this.log = log;
        }

        public void close() {
            log.entries.add("Repository");
        }
    }

    @Test
    void step7_closesDependentsBeforeTheirDependencies() {
        CloseLog log = new CloseLog();
        Container c = new Container().register(CloseLog.class, log);
        c.get(Repository.class);   // creates Pool first, then Repository

        c.close();

        assertEquals(List.of("Repository", "Pool"), log.entries);
    }

    static class Session implements AutoCloseable {
        boolean closed;

        public void close() {
            closed = true;
        }
    }

    @Test
    void step7_doesNotCloseWhatItDidNotOwn() {
        CloseLog log = new CloseLog();
        Session given = new Session();
        Container c = new Container().register(CloseLog.class, log).register(Session.class, given);
        c.get(Pool.class, Container.Scope.PROTOTYPE);   // a new Pool, handed to the caller

        c.close();

        assertFalse(given.closed, "register(...) belongs to the caller");
        assertTrue(log.entries.isEmpty(), "prototypes belong to whoever asked for them");
    }

    @Test
    void step7_registeredObjectIsAlwaysThatObject() {
        Session given = new Session();
        Container c = new Container().register(AutoCloseable.class, given);

        assertSame(given, c.get(AutoCloseable.class, Container.Scope.PROTOTYPE));
        assertSame(given, c.get(Session.class), "reachable by its own class too");
    }

    static class Broken implements AutoCloseable {
        public void close() throws IOException {
            throw new IOException("broken");
        }
    }

    static class AlsoBroken implements AutoCloseable {
        public void close() {
            throw new IllegalStateException("also broken");
        }
    }

    @Test
    void step7_oneFailureDoesNotStopTheRest() {
        CloseLog log = new CloseLog();
        Container c = new Container().register(CloseLog.class, log);
        c.get(Pool.class);
        c.get(Broken.class);
        c.get(AlsoBroken.class);

        var e = assertThrows(Container.DependencyException.class, c::close);

        assertEquals(List.of("Pool"), log.entries);
        assertEquals("also broken", e.getCause().getMessage());   // closed first: reverse order
        assertEquals("broken", e.getSuppressed()[0].getMessage());
    }

    @Test
    void step7_closedContainerRefusesGet_andSecondCloseIsNoop() {
        Container c = new Container().register(Clock.class, FIXED);
        c.close();

        assertThrows(IllegalStateException.class, () -> c.get(Greeter.class));
        assertDoesNotThrow(c::close);
    }

    // ---- step 8: Supplier<T> -----------------------------------------------------

    static class Counter {
        int created;
    }

    static class Expensive {
        Expensive(Counter counter) {
            counter.created++;
        }
    }

    static class LazyUser {
        final Supplier<Expensive> expensive;

        LazyUser(Supplier<Expensive> expensive) {
            this.expensive = expensive;
        }
    }

    @Test
    void step8_supplierDefersCreationUntilGet() {
        Counter counter = new Counter();
        Container c = new Container().register(Counter.class, counter);

        LazyUser user = c.get(LazyUser.class);
        assertEquals(0, counter.created, "not created together with its owner");

        Expensive first = user.expensive.get();
        Expensive second = user.expensive.get();
        assertEquals(1, counter.created);
        assertSame(first, second, "Expensive is a singleton, the supplier respects that");
    }

    static class Ticket {
    }

    static class TicketMachine {
        final Supplier<Ticket> tickets;

        TicketMachine(Supplier<Ticket> tickets) {
            this.tickets = tickets;
        }
    }

    @Test
    void step8_supplierOfPrototype_givesNewInstanceEachCall() {
        Container c = new Container().bind(Ticket.class, Ticket.class, Container.Scope.PROTOTYPE);
        TicketMachine machine = c.get(TicketMachine.class);

        assertNotSame(machine.tickets.get(), machine.tickets.get());
    }

    static class RawSupplier {
        @SuppressWarnings("rawtypes")
        RawSupplier(Supplier supplier) {
        }
    }

    @Test
    void step8_rawSupplier_isAnError() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(RawSupplier.class));

        assertTrue(e.getMessage().contains("must be Supplier<SomeClass>"), e.getMessage());
    }

    // ---- step 9: named beans -----------------------------------------------------

    interface PaymentProvider {
        String name();
    }

    static class StandardPayments implements PaymentProvider {
        public String name() {
            return "standard";
        }
    }

    @Named("express")
    static class ExpressPayments implements PaymentProvider {
        public String name() {
            return "express";
        }
    }

    static class Checkout {
        final PaymentProvider fast;
        final PaymentProvider standard;

        Checkout(@Named("express") PaymentProvider fast, PaymentProvider standard) {
            this.fast = fast;
            this.standard = standard;
        }
    }

    @Test
    void step9_nameOnTheImplementationClass_selectsIt() {
        Container c = new Container()
                .bind(PaymentProvider.class, StandardPayments.class)
                .bind(PaymentProvider.class, ExpressPayments.class);   // @Named("express") on the class

        Checkout checkout = c.get(Checkout.class);

        assertEquals("express", checkout.fast.name());
        assertEquals("standard", checkout.standard.name());
    }

    @Test
    void step9_namedBeanIsNeverGuessed() {
        Container c = new Container().bind(PaymentProvider.class, StandardPayments.class);

        var e = assertThrows(Container.DependencyException.class, () -> c.get(Checkout.class));

        assertEquals("No binding for @Named(\"express\") PaymentProvider (required by Checkout):"
                + " bind an implementation annotated with @Named(\"express\")", e.getMessage());
    }

    @Test
    void step9_implementationIsFetchedByItsOwnClass_sameInstanceAsInjected() {
        Container c = new Container()
                .bind(PaymentProvider.class, StandardPayments.class)
                .bind(PaymentProvider.class, ExpressPayments.class);

        assertEquals("standard", c.get(PaymentProvider.class).name());
        assertSame(c.get(StandardPayments.class), c.get(PaymentProvider.class));
        assertSame(c.get(ExpressPayments.class), c.get(Checkout.class).fast);
    }

    @Test
    void step9_namedFactory() {
        Container c = new Container()
                .bind(PaymentProvider.class, x -> () -> "standard")
                .bind("express", PaymentProvider.class, x -> () -> "express (lambda)");

        assertEquals("express (lambda)", c.get(Checkout.class).fast.name());
        assertEquals("standard", c.get(Checkout.class).standard.name());
    }

    // ---- step 9b: choosing an implementation at runtime: Map<String, X> ----------

    @Named("crypto")
    static class CryptoPayments implements PaymentProvider {
        public String name() {
            return "crypto";
        }
    }

    static class PaymentRouter {
        final Map<String, PaymentProvider> providers;

        PaymentRouter(Map<String, PaymentProvider> providers) {
            this.providers = providers;
        }

        String pay(String method) {   // method comes from a request, a setting, a user's choice...
            PaymentProvider provider = providers.get(method);
            if (provider == null) {
                throw new IllegalArgumentException("Unknown payment method: " + method);
            }
            return provider.name();
        }
    }

    @Test
    void step9b_mapHoldsEveryNamedImplementation() {
        Container c = new Container()
                .bind(PaymentProvider.class, StandardPayments.class)   // unnamed: not in the map
                .bind(PaymentProvider.class, ExpressPayments.class)
                .bind(PaymentProvider.class, CryptoPayments.class)
                .bind("test", PaymentProvider.class, x -> () -> "test (lambda)");

        PaymentRouter router = c.get(PaymentRouter.class);

        assertEquals(List.of("express", "crypto", "test"), List.copyOf(router.providers.keySet()));
        assertEquals("crypto", router.pay("crypto"));
        assertEquals("test (lambda)", router.pay("test"));
        assertThrows(IllegalArgumentException.class, () -> router.pay("cash"));
        assertSame(c.get(ExpressPayments.class), router.providers.get("express"));
        assertThrows(UnsupportedOperationException.class, () -> router.providers.put("x", null));
    }

    @Test
    void step9b_noNamedImplementations_givesEmptyMap() {
        assertTrue(new Container().get(PaymentRouter.class).providers.isEmpty());
    }

    static class BadMap {
        BadMap(Map<Integer, PaymentProvider> providers) {
        }
    }

    @Test
    void step9b_mapKeyMustBeString() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(BadMap.class));

        assertTrue(e.getMessage().contains("must be Map<String, SomeClass>"), e.getMessage());
    }

    static class TicketOffice {
        final Map<String, Supplier<Ticket>> tickets;

        TicketOffice(Map<String, Supplier<Ticket>> tickets) {
            this.tickets = tickets;
        }
    }

    @Test
    void step9b_mapOfSuppliers_createsOnlyWhatIsAskedFor() {
        Counter counter = new Counter();
        Container c = new Container()
                .bind("a", Ticket.class, x -> { counter.created++; return new Ticket(); })
                .bind("b", Ticket.class, x -> { counter.created++; return new Ticket(); });

        TicketOffice office = c.get(TicketOffice.class);
        assertEquals(List.of("a", "b"), List.copyOf(office.tickets.keySet()));
        assertEquals(0, counter.created, "nothing created yet");

        Ticket a = office.tickets.get("a").get();
        assertEquals(1, counter.created, "only \"a\"");
        assertSame(a, office.tickets.get("a").get(), "singleton: the supplier returns the same one");
    }

    @Test
    void step9b_validateChecksLazyMapMembersToo() {
        Container c = new Container().bind(PaymentProvider.class, BrokenPayments.class);

        var e = assertThrows(Container.DependencyException.class, () -> c.validate(LazyRouter.class));

        assertTrue(e.getMessage().contains("No binding for UserRepo (required by BrokenPayments)"), e.getMessage());
    }

    static class LazyRouter {
        LazyRouter(Map<String, Supplier<PaymentProvider>> providers) {
        }
    }

    @Named("broken")
    static class BrokenPayments implements PaymentProvider {
        BrokenPayments(UserRepo repo) {
        }

        public String name() {
            return "broken";
        }
    }

    @Test
    void step9b_validateChecksEveryMapMember() {
        Container c = new Container().bind(PaymentProvider.class, BrokenPayments.class);

        var e = assertThrows(Container.DependencyException.class, () -> c.validate(PaymentRouter.class));

        assertTrue(e.getMessage().contains("No binding for UserRepo (required by BrokenPayments)"), e.getMessage());
    }

    static class LazyCheckout {
        final Supplier<PaymentProvider> fast;

        LazyCheckout(@Named("express") Supplier<PaymentProvider> fast) {
            this.fast = fast;
        }
    }

    @Test
    void step9_nameAppliesToSupplierTarget() {
        Container c = new Container().bind(PaymentProvider.class, ExpressPayments.class);

        assertEquals("express", c.get(LazyCheckout.class).fast.get().name());
    }

    @Test
    void step9_registeredInstanceIsNamedByItsClassToo() {
        Container c = new Container()
                .register(PaymentProvider.class, new ExpressPayments())
                .bind(PaymentProvider.class, StandardPayments.class);

        assertEquals("express", c.get(Checkout.class).fast.name());
    }

    // ---- step 10: validate the graph at startup ---------------------------------

    @Test
    void step10_validGraph_isCheckedWithoutCreatingAnything() {
        Counter counter = new Counter();
        Container c = new Container().register(Counter.class, counter);

        c.validate(LazyUser.class, Expensive.class);

        assertEquals(0, counter.created);
    }

    static class App {
        App(UserRepo repo, Db db, A a, Ambiguous ambiguous, Checkout checkout) {
        }
    }

    @Test
    void step10_reportsEveryProblemAtOnce() {
        Container c = new Container()
                .config(configWith("db.poolSize", null)::get)
                .env(ENV::get)
                .bind(PaymentProvider.class, StandardPayments.class);

        var e = assertThrows(Container.DependencyException.class, () -> c.validate(App.class));

        String m = e.getMessage();
        assertTrue(m.startsWith("5 problem(s) in the dependency graph:"), m);
        assertTrue(m.contains("No binding for UserRepo (required by App)"), m);
        assertTrue(m.contains("Missing config \"db.poolSize\" required by Db"), m);
        assertTrue(m.contains("Dependency cycle: A -> B -> C -> A"), m);
        assertTrue(m.contains("ContainerTest$Ambiguous has 2 constructors"), m);
        assertTrue(m.contains("No binding for @Named(\"express\") PaymentProvider (required by App -> Checkout)"), m);
    }

    static class NeedsRepoLater {
        NeedsRepoLater(Supplier<UserRepo> repo) {
        }
    }

    @Test
    void step10_supplierTargetsAreCheckedToo() {
        // get() would succeed here and fail only on the first supplier.get(); validate() catches it upfront.
        var e = assertThrows(Container.DependencyException.class,
                () -> new Container().validate(NeedsRepoLater.class));

        assertTrue(e.getMessage().contains("No binding for UserRepo"), e.getMessage());
    }

    @Test
    void step10_registeredTypesAreRootsAutomatically() {
        Container c = new Container().bind(UserRepo.class, InMemoryUserRepo.class).bind(Greeter.class, Greeter.class);

        var e = assertThrows(Container.DependencyException.class, c::validate);

        assertTrue(e.getMessage().contains("No binding for Clock (required by Greeter)"), e.getMessage());
    }

    @Test
    void step10_factoryLambdasAreOpaque() {
        // The lambda's body is code, not metadata: validate() cannot know it will fail.
        Container c = new Container().bind(UserRepo.class, x -> {
            throw new IllegalStateException("not configured");
        });

        assertDoesNotThrow(() -> c.validate());
        assertThrows(IllegalStateException.class, () -> c.get(UserRepo.class));
    }

    // ---- failures inside user code ---------------------------------------------

    static class Exploding {
        Exploding() {
            throw new IllegalStateException("boom");
        }
    }

    @Test
    void constructorFailure_isUnwrappedFromReflection() {
        var e = assertThrows(Container.DependencyException.class, () -> new Container().get(Exploding.class));

        assertInstanceOf(IllegalStateException.class, e.getCause());
        assertEquals("boom", e.getCause().getMessage());
    }
}
