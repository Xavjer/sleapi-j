package esa.sle.build;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

/**
 * {@code osgiBundle { ... }}: the OSGi headers of a jar (P1.3), turned into bnd instructions by
 * {@link OsgiBundlePlugin}. bnd computes {@code Import-Package}; exports get the project version.
 */
public abstract class OsgiBundleExtension
{
    /** {@code Bundle-Name}; defaults to the project name. */
    public abstract Property<String> getName();

    /** Packages (bnd globs allowed) exported from the jar's own content, versioned with the project. */
    public abstract ListProperty<String> getExports();

    /** {@code Require-Bundle} entries, as in 5.1.8; their packages are not imported a second time. */
    public abstract ListProperty<String> getRequiredBundles();

    /**
     * Import clauses that override what bnd derives, placed before the computed rest. Used for OSGi
     * APIs: bnd would take the version of the API jar compiled against, which is newer than the
     * frameworks 5.1.8 runs on.
     */
    public abstract ListProperty<String> getImports();

    /** Packages not to import, in addition to those of the required bundles (for example nested jars). */
    public abstract ListProperty<String> getNotImported();

    /** Further bnd instructions or headers, one per entry, such as {@code Main-Class: ...}. */
    public abstract ListProperty<String> getInstructions();
}
