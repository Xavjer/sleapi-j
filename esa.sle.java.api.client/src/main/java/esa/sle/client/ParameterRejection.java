package esa.sle.client;

/** Why a provider rejects a GET-PARAMETER. */
public enum ParameterRejection implements Rejection
{
    /** The provider does not know the parameter, or the service version does not have it. */
    UNKNOWN_PARAMETER
}
