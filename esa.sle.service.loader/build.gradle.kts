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
    exports = listOf("esa.sle.service.loader", "esa.sle.service.loader.impl")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
        "esa.sle.sicf.si.descriptors",
        "esa.sle.osgi",
    )
}
