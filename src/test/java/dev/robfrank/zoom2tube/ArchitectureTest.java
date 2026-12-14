package dev.robfrank.zoom2tube;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.robfrank.zoom2tube");

    @Test
    void domainDependsOnlyOnJdk() {
        noClasses().that().resideInAPackage("..zoom2tube.domain..")
                .should().dependOnClassesThat().resideOutsideOfPackages("java..", "..zoom2tube.domain..")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void applicationAndPortsDependOnlyOnDomainAndJdk() {
        noClasses().that().resideInAnyPackage("..zoom2tube.application..", "..zoom2tube.port..")
                .should().dependOnClassesThat().resideOutsideOfPackages("java..", "..zoom2tube.domain..",
                        "..zoom2tube.application..", "..zoom2tube.port..")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void adaptersDoNotDependOnEachOther() {
        slices().matching("..zoom2tube.adapter.(*).(*)..")
                .should().notDependOnEachOther()
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void onlyBootstrapDependsOnAdapters() {
        noClasses().that().resideOutsideOfPackages("..zoom2tube.bootstrap..", "..zoom2tube.adapter..")
                .should().dependOnClassesThat().resideInAPackage("..zoom2tube.adapter..")
                .allowEmptyShould(true)
                .check(CLASSES);
    }
}
