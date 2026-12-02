// Test support (Phase 5, P5.3): an SLE provider in the test JVM on a free port, with the matching
// user configuration, and a JUnit extension around it, so an application can test its SLE client
// without a ground station. JUnit is the consumer's: compile only here.
plugins {
    id("sle.java-library")
    id("sle.strict-checks")
    id("sle.publish")
}

description = "Test support for SLE applications: a provider in the test JVM and a JUnit extension around it"

strictChecks {
    nullSafePackages = listOf("esa.sle.testing")
}

dependencies {
    api(project(":esa.sle.java.api.client"))
    compileOnly(platform(libs.junit.bom))
    compileOnly(libs.junit.api)
}
