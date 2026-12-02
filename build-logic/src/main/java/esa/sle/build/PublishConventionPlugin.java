package esa.sle.build;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.repositories.PasswordCredentials;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.plugins.MavenPublishPlugin;
import org.gradle.api.tasks.javadoc.Javadoc;
import org.gradle.external.javadoc.StandardJavadocDocletOptions;

/**
 * {@code sle.publish}: a module that is released (roadmap P7.1). It gets a sources and a Javadoc
 * jar and a Maven publication whose POM names the licence and the repository. The repository is
 * GitHub Packages of this fork; the release workflow passes the credentials as the Gradle
 * properties {@code GitHubPackagesUsername} and {@code GitHubPackagesPassword}.
 * <p>
 * Javadoc checks the comments of the modules written for this fork ({@code sle.strict-checks});
 * the code taken over from 5.1.8 is documented as it is.
 */
public final class PublishConventionPlugin implements Plugin<Project>
{
    static final String REPOSITORY = "Xavjer/sleapi-j";

    @Override
    public void apply(Project project)
    {
        project.getPluginManager().apply(MavenPublishPlugin.class);
        JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
        java.withSourcesJar();
        java.withJavadocJar();

        project.getTasks().withType(Javadoc.class).configureEach(javadoc -> {
            StandardJavadocDocletOptions options = (StandardJavadocDocletOptions) javadoc.getOptions();
            options.setEncoding("UTF-8");
            options.setDocTitle(project.getName() + " " + project.getVersion());
            options.addBooleanOption("quiet", true);
            // no generation date in the pages: the Javadoc jar must be reproducible like the others (P1.4)
            options.addBooleanOption("notimestamp", true);
            boolean strict = project.getPluginManager().hasPlugin("sle.strict-checks");
            // every public type of the new modules has a comment; members do not all need one
            options.addBooleanOption("Xdoclint:" + (strict ? "all,-missing" : "none"), true);
        });

        PublishingExtension publishing = project.getExtensions().getByType(PublishingExtension.class);
        publishing.getPublications().create("maven", MavenPublication.class, publication -> {
            publication.from(project.getComponents().getByName("java"));
            publication.pom(pom -> {
                pom.getName().set(project.getName());
                pom.getDescription().set(project.provider(() -> project.getDescription() != null
                        ? project.getDescription()
                        : "SLE API for Java (fork of ESA's sleapi-j 5.1.8): " + project.getName()));
                pom.getUrl().set("https://github.com/" + REPOSITORY);
                pom.licenses(licenses -> licenses.license(license -> {
                    license.getName().set("European Space Agency Public License (ESA-PL) Weak Copyleft (Type 2) v2.4");
                    license.getUrl().set("https://github.com/" + REPOSITORY + "/blob/main/LICENSE");
                }));
                pom.scm(scm -> {
                    scm.getUrl().set("https://github.com/" + REPOSITORY);
                    scm.getConnection().set("scm:git:https://github.com/" + REPOSITORY + ".git");
                });
            });
        });
        publishing.getRepositories().maven(repository -> {
            repository.setName("GitHubPackages");
            repository.setUrl(project.uri("https://maven.pkg.github.com/" + REPOSITORY));
            repository.credentials(PasswordCredentials.class);
        });
    }
}
