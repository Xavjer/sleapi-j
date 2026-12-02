// Service instance configuration: descriptors.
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
}

osgiBundle {
    exports = listOf("esa.sle.sicf.si.descriptors")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
}
