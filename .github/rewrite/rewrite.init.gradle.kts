// One-off (roadmap P2.2): OpenRewrite's Java 25 migration as a dry run, without changing the build.
initscript {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.openrewrite:plugin:latest.release")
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
