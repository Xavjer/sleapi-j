// Service instance configuration: file parser.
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
    api(project(":esa.sle.sicf.si.descriptors"))
}

tasks.jar {
    manifest.from("META-INF/MANIFEST.MF")
}
