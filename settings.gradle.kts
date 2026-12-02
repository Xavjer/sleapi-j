// The library (core, SI configuration, optional OSGi integration), ESA's test harness and the
// verification project that tests them (roadmap P0.3 to P0.7, part of this build since P1.1b).
pluginManagement {
    includeBuild("build-logic")
    // The convention plugins' own dependencies (bnd) are plain Maven Central artifacts; without this
    // they would be fetched through the plugin portal's mirror of Central, which fails intermittently.
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "sleapi-j"

include(
    "esa.sle.java.api.client",
    "esa.sle.java.api.core",
    "esa.sle.java.api.core.test.harness",
    "esa.sle.java.api.si.config",
    "esa.sle.java.api.testing",
    "esa.sle.java.api.osgi",
    "verification",
)
