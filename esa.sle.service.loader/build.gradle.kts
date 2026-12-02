// OSGi: loads service instances into the API (optional, decision D2).
plugins {
    id("sle.osgi")
}

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("src"))
        resources.exclude("**/*.java")
    }
}

dependencies {
    api(project(":esa.sle.java.api.core"))
    api(project(":esa.sle.sicf.si.descriptors"))
    api(project(":esa.sle.osgi"))
    compileOnly(libs.osgi.core)
    compileOnly(libs.osgi.component)
}

osgiBundle {
    // lowest API versions of the frameworks 5.1.8 named (Equinox 3.10.1, org.eclipse.osgi.services 3.4.0)
    imports = listOf(
        "org.osgi.framework;version=\"[1.8,2)\"",
        "org.osgi.service.component;version=\"[1.2,2)\"",
    )
    exports = listOf("esa.sle.service.loader", "esa.sle.service.loader.impl")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
        "esa.sle.sicf.si.descriptors",
        "esa.sle.osgi",
    )
}
