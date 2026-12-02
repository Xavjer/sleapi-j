// Service instance configuration: descriptors.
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
    api(project(":esa.sle.java.api.core"))
}

tasks.jar {
    manifest.from("META-INF/MANIFEST.MF")
}
