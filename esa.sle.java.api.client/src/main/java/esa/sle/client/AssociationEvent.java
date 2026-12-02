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

    /** Provider side: a user's BIND was accepted. */
    record Bound(String initiator, int version) implements AssociationEvent
    {
    }

    /** Provider side: the user released the association with UNBIND. */
    record Unbound(UnbindReason reason) implements AssociationEvent
    {
    }
}
