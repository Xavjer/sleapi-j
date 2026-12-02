// ESA's test harness (THApiexe), driven by the control files in esa.sle.java.api.feature/test_procedures.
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
