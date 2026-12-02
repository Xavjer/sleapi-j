// ESA's test harness (THApiexe), driven by the control files in procedures/ (run by the verification
// project's harness tests).
plugins {
    id("sle.osgi")
}

dependencies {
    implementation(project(":esa.sle.java.api.core"))
}

osgiBundle {
    name = "SLE API Test Harness"
    exports = listOf("esa.sle.impl.tst.*")
    requiredBundles = listOf(
        "esa.sle.java.api.core;bundle-version=\"5.1.1\"",
    )
    instructions = listOf("Main-Class: esa.sle.impl.tst.systst.THApiexe", "Automatic-Module-Name: esa.sle.java.api.core.test.harness")
}
