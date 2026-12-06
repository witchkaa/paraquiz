package dev.paraquiz;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0015: the hexagon's dependency rules, enforced on every build. */
class ArchitectureTest {

    private static final String ROOT = "dev.paraquiz";
    private static final String DOMAIN = ROOT + ".domain..";
    private static final String APPLICATION = ROOT + ".application..";
    private static final String ADAPTER = ROOT + ".adapter..";
    private static final String CONFIG = ROOT + ".config..";

    private static final JavaClasses PRODUCTION =
            new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages(ROOT);

    /** Static methods that read the wall clock; owner class -> method names. */
    private static final Map<Class<?>, Set<String>> WALL_CLOCK_READS = Map.of(
            System.class, Set.of("currentTimeMillis", "nanoTime"),
            Instant.class, Set.of("now"),
            LocalDate.class, Set.of("now"),
            LocalDateTime.class, Set.of("now"),
            OffsetDateTime.class, Set.of("now"),
            ZonedDateTime.class, Set.of("now"),
            Clock.class, Set.of("systemUTC", "systemDefaultZone", "system"),
            InstantSource.class, Set.of("system"));

    /** ADR-0005: time in the domain comes only from the injected InstantSource. */
    private static final ArchCondition<JavaClass> NOT_READ_THE_WALL_CLOCK =
            new ArchCondition<>("not read the wall clock (System.currentTimeMillis, Instant.now(), ...)") {
                @Override
                public void check(JavaClass javaClass, ConditionEvents events) {
                    for (JavaMethodCall call : javaClass.getMethodCallsFromSelf()) {
                        if (readsWallClock(call)) {
                            events.add(SimpleConditionEvent.violated(call, call.getDescription()));
                        }
                    }
                }
            };

    private static boolean readsWallClock(JavaMethodCall call) {
        return WALL_CLOCK_READS.entrySet().stream()
                .anyMatch(entry -> call.getTargetOwner().isEquivalentTo(entry.getKey())
                        && entry.getValue().contains(call.getName()));
    }

    private static void check(ArchRule rule) {
        rule.check(PRODUCTION);
    }

    @Nested
    class Rule1DomainIsPureJava {

        @Test
        void domainDependsOnlyOnItselfAndTheJdk() {
            check(classes().that().resideInAPackage(DOMAIN)
                    .should().onlyDependOnClassesThat().resideInAnyPackage(DOMAIN, "java.."));
        }

        @Test
        void domainDoesNotReadTheWallClock() {
            check(classes().that().resideInAPackage(DOMAIN).should(NOT_READ_THE_WALL_CLOCK));
        }
    }

    @Nested
    class Rule2ApplicationDependsOnlyOnTheDomain {

        @Test
        void applicationDependsOnlyOnDomainAndTheJdk() {
            check(classes().that().resideInAPackage(APPLICATION)
                    .should().onlyDependOnClassesThat().resideInAnyPackage(APPLICATION, DOMAIN, "java.."));
        }

        @Test
        void innerLayersDoNotKnowAdaptersOrConfig() {
            check(noClasses().that().resideInAnyPackage(DOMAIN, APPLICATION)
                    .should().dependOnClassesThat().resideInAnyPackage(ADAPTER, CONFIG));
        }
    }

    @Nested
    class Rule3AdaptersAreIndependent {

        @Test
        void adaptersDoNotDependOnEachOther() {
            check(slices().matching(ROOT + ".adapter.(*).(*)..").should().notDependOnEachOther());
        }

        @Test
        void adaptersDoNotDependOnConfig() {
            check(noClasses().that().resideInAPackage(ADAPTER).should().dependOnClassesThat().resideInAPackage(CONFIG));
        }
    }

    @Nested
    class Rule4SpringOnlyInAdaptersAndConfig {

        @Test
        void onlyAdaptersConfigAndTheBootClassUseSpring() {
            check(noClasses().that().resideOutsideOfPackages(ADAPTER, CONFIG)
                    .and().doNotBelongToAnyOf(ParaquizApplication.class)
                    .should().dependOnClassesThat().resideInAnyPackage("org.springframework..")
                    .as("Spring annotations and types are used only in adapter.. and config.. (ADR-0015 rule 4)"));
        }
    }
}
