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
        mavenCentral {
            // The own modules are projects of this build and never on Maven Central. Without this, a
            // failed version lookup of esa.sle.java (429 Too Many Requests) disabled the repository
            // for every other module of the build.
            content { excludeGroup("esa.sle.java") }
        }
        // The interop counterpart (verification, P0.6): the fork Xavjer/jsle with the fixes of J1 to J7,
        // from the assets of its GitHub releases, and from nowhere else
        exclusiveContent {
            forRepository {
                ivy {
                    name = "jsleReleases"
                    url = uri("https://github.com/Xavjer/jsle/releases/download")
                    patternLayout {
                        artifact("v[revision]/[artifact]-[revision](-[classifier]).[ext]")
                    }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("org.yamcs", "jsle") }
        }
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
    "examples",
    "verification",
)
