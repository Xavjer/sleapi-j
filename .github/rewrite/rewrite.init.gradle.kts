// One-off (roadmap P2.2): OpenRewrite's Java 25 migration as a dry run, without changing the build.
initscript {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        // 7.41.0 names a rewrite-bom that has not reached Maven Central yet
        classpath("org.openrewrite:plugin:[7.0,7.41.0)")
    }
}

rootProject {
    apply<org.openrewrite.gradle.RewritePlugin>()
    dependencies {
        add("rewrite", "org.openrewrite.recipe:rewrite-migrate-java:latest.release")
    }
    configure<org.openrewrite.gradle.RewriteExtension> {
        activeRecipe("org.openrewrite.java.migrate.UpgradeToJava25")
    }
}
