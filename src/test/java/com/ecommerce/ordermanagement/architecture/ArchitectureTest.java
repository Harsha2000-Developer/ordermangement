package com.ecommerce.ordermanagement.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Checks that the code keeps its layers:
 *
 * <pre>
 * controller  (HTTP endpoints)         uses  dto + service
 * service     (business rules)         uses  model + repository + event.outgoing
 * repository  (database access, JPA)   uses  model
 * event       (Kafka in and out)       incoming calls service, outgoing is called by service
 * </pre>
 */
@AnalyzeClasses(packages = "com.ecommerce.ordermanagement", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule layers = layeredArchitecture().consideringOnlyDependenciesInLayers()
            .layer("controller").definedBy("..controller..")
            .layer("dto").definedBy("..dto..")
            .layer("service").definedBy("..service..")
            .layer("repository").definedBy("..repository..")
            .layer("model").definedBy("..model..")
            .layer("event").definedBy("..event..")
            .whereLayer("controller").mayNotBeAccessedByAnyLayer()
            .whereLayer("dto").mayOnlyBeAccessedByLayers("controller", "service")
            .whereLayer("service").mayOnlyBeAccessedByLayers("controller", "event")
            .whereLayer("repository").mayOnlyBeAccessedByLayers("service", "event");

    @ArchTest
    static final ArchRule controllersDoNotTouchTheDatabase = noClasses().that().resideInAPackage("..controller..")
            .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..event..");

    @ArchTest
    static final ArchRule modelsAndServicesAreFreeOfWebTypes = noClasses()
            .that().resideInAnyPackage("..model..", "..service..", "..repository..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.web..", "jakarta.servlet..");
}
