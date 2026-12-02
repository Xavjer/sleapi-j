// OSGi declarative services around the API (optional, decision D2).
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
    compileOnly(libs.osgi.core)
    compileOnly(libs.osgi.component)
}

osgiBundle {
    // lowest API versions of the frameworks 5.1.8 named (Equinox 3.10.1, org.eclipse.osgi.services 3.4.0)
    imports = listOf(
        "org.osgi.framework;version=\"[1.8,2)\"",
        "org.osgi.service.component;version=\"[1.2,2)\"",
    )
    exports = listOf("esa.sle.osgi", "esa.sle.osgi.impl")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
}
