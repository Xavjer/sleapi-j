// Simplified client API (Phase 4): typed configuration, AutoCloseable lifecycle, futures and
// records instead of HRESULT, queryInterface and CDS byte arrays. Built on ccsds.sle.api.* and
// the ESLE_APIBuilder only.
plugins {
    id("sle.osgi")
    id("sle.strict-checks")
    id("sle.publish")
}

description = "Simplified API on top of the CCSDS SLE API: typed configuration, futures, records and policies for both sides of all five services"

strictChecks {
    nullSafePackages = listOf("esa.sle.client")
}

dependencies {
    api(project(":esa.sle.java.api.core"))
}

osgiBundle {
    exports = listOf("esa.sle.client")
    // JSpecify annotations are for compilers and IDEs; the bundle runs without them
    imports = listOf("org.jspecify.annotations;resolution:=optional")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
}
