// Service instance configuration: descriptors and the file parser. Until P1.1b these were the
// bundles esa.sle.sicf.si.descriptors and esa.sle.sicf.si.parser.file (decision D2).
plugins {
    id("sle.osgi")
    id("sle.publish")
}

description = "Service instance descriptors and the parser of SLE service instance configuration files"

dependencies {
    api(project(":esa.sle.java.api.core"))
}

osgiBundle {
    exports = listOf("esa.sle.sicf.si.descriptors", "esa.sle.sicf.si.parser.file")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
}
