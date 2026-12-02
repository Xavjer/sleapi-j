// Main build (roadmap P1.1). The Tycho build (pom.xml) stays until P1.4 so both can be compared;
// verification/ is a separate build that tests the jars of either.
pluginManagement {
    includeBuild("build-logic")
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "sleapi-j"

include(
    "esa.sle.java.api.core",
    "esa.sle.java.api.core.test.harness",
    "esa.sle.sicf.si.descriptors",
    "esa.sle.sicf.si.parser.file",
    "esa.sle.osgi",
    "esa.sle.service.loader",
    "esa.sle.si.repository",
)
