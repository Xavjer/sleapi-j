// ESA's test harness (THApiexe), driven by the control files in esa.sle.java.api.feature/test_procedures.
plugins {
    id("sle.java-library")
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

tasks.jar {
    manifest.from("META-INF/MANIFEST.MF")
}
