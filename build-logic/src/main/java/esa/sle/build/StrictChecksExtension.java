package esa.sle.build;

import org.gradle.api.provider.ListProperty;

/** {@code strictChecks { nullSafePackages = listOf("esa.sle.client") }} */
public abstract class StrictChecksExtension
{
    /** Packages NullAway checks; each has a {@code package-info.java} with {@code @NullMarked}. */
    public abstract ListProperty<String> getNullSafePackages();
}
