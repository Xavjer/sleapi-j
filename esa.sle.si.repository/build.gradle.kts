// OSGi: service instance repository backed by the file parser (optional, decision D2).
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
    api(project(":esa.sle.sicf.si.parser.file"))
    api(project(":esa.sle.service.loader"))
    compileOnly(libs.osgi.core)
    compileOnly(libs.osgi.component)
}

tasks.jar {
    manifest.from("META-INF/MANIFEST.MF")
}
