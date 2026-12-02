package esa.sle.client;

/** Events of the association itself, common to all services. */
public sealed interface AssociationEvent
{
    /** The peer aborted the association, or this API did (for example on a return timeout). */
    record Aborted(String originator, String diagnostic) implements AssociationEvent
    {
    }

    /** The connection broke down below SLE (TCP, heartbeat, TML protocol). */
    record ProtocolAborted(String diagnostic) implements AssociationEvent
    {
    }

    /** The provision period of the service instance has ended. */
    record ProvisionPeriodEnded() implements AssociationEvent
    {
    }
}
