package com.ecommerce.ordermanagement.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Keeps the package structure honest as the code grows. */
@AnalyzeClasses(packages = "com.ecommerce.ordermanagement", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule layers = layeredArchitecture().consideringOnlyDependenciesInLayers()
            .layer("api").definedBy("..api..")
            .layer("config").definedBy("..config..")
            .layer("domain").definedBy("..domain..")
            .layer("persistence").definedBy("..persistence..")
            .layer("events").definedBy("..events..")
            .layer("messaging").definedBy("..messaging..")
            .whereLayer("api").mayNotBeAccessedByAnyLayer()
            .whereLayer("messaging").mayOnlyBeAccessedByLayers("config")
            .whereLayer("domain").mayOnlyBeAccessedByLayers("api", "persistence", "events", "messaging")
            .whereLayer("persistence").mayOnlyBeAccessedByLayers("domain", "events");

    @ArchTest
    static final ArchRule apiDoesNotUseRepositories = noClasses().that().resideInAPackage("..api..")
            .should().dependOnClassesThat().resideInAnyPackage("..persistence..", "..events..");

    @ArchTest
    static final ArchRule domainIsFreeOfKafkaTypes = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..");

    @ArchTest
    static final ArchRule domainIsFreeOfWebTypes = noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework.web..", "jakarta.servlet..");
}
