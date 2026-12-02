// Simplified client API (Phase 4): typed configuration, AutoCloseable lifecycle, futures and
// records instead of HRESULT, queryInterface and CDS byte arrays. Built on ccsds.sle.api.* and
// the ESLE_APIBuilder only.
plugins {
    id("sle.osgi")
}

dependencies {
    api(project(":esa.sle.java.api.core"))
}

osgiBundle {
    exports = listOf("esa.sle.client")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
}
