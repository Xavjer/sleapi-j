package esa.sle.build;

import org.gradle.api.file.ConfigurableFileCollection;

/** {@code asn1 { modules.from(...) }}: the ASN.1 modules to compile, in the order given. */
public abstract class Asn1Extension
{
    public abstract ConfigurableFileCollection getModules();
}
