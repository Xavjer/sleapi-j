package esa.sle.client;

/** A user's BIND as a provider sees it, after the API checked identity, instance and version. */
public record BindRequest(String initiator, int version)
{
}
