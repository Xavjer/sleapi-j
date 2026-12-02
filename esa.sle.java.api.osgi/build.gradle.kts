// OSGi integration, optional (decision D2): the library instance as a DS component, the service
// loader and the service instance repository. Until P1.1b these were the bundles esa.sle.osgi,
// esa.sle.service.loader and esa.sle.si.repository.
plugins {
    id("sle.osgi")
    id("sle.publish")
}

description = "Optional OSGi integration of the SLE API: library instance, service loader and service instance repository as DS components"

dependencies {
    api(project(":esa.sle.java.api.core"))
    api(project(":esa.sle.java.api.si.config"))
    compileOnly(libs.osgi.core)
    compileOnly(libs.osgi.component)
}

osgiBundle {
    // lowest API versions of the frameworks 5.1.8 named (Equinox 3.10.1, org.eclipse.osgi.services 3.4.0)
    imports = listOf(
        "org.osgi.framework;version=\"[1.8,2)\"",
        "org.osgi.service.component;version=\"[1.2,2)\"",
    )
    exports = listOf(
        "esa.sle.osgi",
        "esa.sle.osgi.impl",
        "esa.sle.service.loader",
        "esa.sle.service.loader.impl",
        "esa.sle.si.repository",
    )
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
        "esa.sle.java.api.si.config",
    )
}
