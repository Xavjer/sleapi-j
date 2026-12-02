package esa.sle.client;

/** Delivery mode of a return service instance, set by the provider. */
public enum DeliveryMode
{
    /** Online; frames the user does not take in time are discarded. */
    TIMELY_ONLINE,
    /** Online; the provider holds back data until the user takes it. */
    COMPLETE_ONLINE,
    /** From storage, for a period of earth receive times given in START. */
    OFFLINE
}
