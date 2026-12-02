package esa.sle.client;

/** State of a service instance in its association (CCSDS 911.1 and siblings, state tables). */
public enum InstanceState
{
    UNBOUND, BIND_PENDING, BOUND, UNBIND_PENDING, START_PENDING, ACTIVE, STOP_PENDING
}
