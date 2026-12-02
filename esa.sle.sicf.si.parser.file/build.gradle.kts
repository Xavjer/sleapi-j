// Service instance configuration: file parser.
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
}

osgiBundle {
    exports = listOf("esa.sle.sicf.si.parser.file")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
        "esa.sle.sicf.si.descriptors",
    )
}
