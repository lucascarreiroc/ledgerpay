package dev.ledgerpay.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Executable architecture documentation: the build fails if a layer boundary is crossed. */
@AnalyzeClasses(packages = "dev.ledgerpay", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule domainIsFrameworkIndependent = classes()
            .that().resideInAPackage("..domain..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage("..domain..", "java..", "jakarta.persistence..");

    @ArchTest
    static final ArchRule applicationDoesNotKnowAboutWeb = noClasses()
            .that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAPackage("..web..");

    @ArchTest
    static final ArchRule webOnlyTalksToApplicationServices = noClasses()
            .that().resideInAPackage("..web..")
            .should().dependOnClassesThat().resideInAnyPackage("..infrastructure..", "..persistence..");

    @ArchTest
    static final ArchRule applicationUsesPortsForOutbox = noClasses()
            .that().resideInAPackage("..application..")
            .should().dependOnClassesThat().resideInAnyPackage("..infrastructure.outbox..", "..infrastructure.security..");

    @ArchTest
    static final ArchRule noCycles = slices().matching("dev.ledgerpay.(*)..").should().beFreeOfCycles();
}
