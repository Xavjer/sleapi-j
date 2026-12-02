package esa.sle.client;

/**
 * A THROW-EVENT of a CLTU or FSP user, as the provider application sees it.
 *
 * @param invocationId the event invocation identification, in sequence from 0
 * @param eventId what the user wants to happen, agreed with the provider
 */
@SuppressWarnings("ArrayRecordComponent") // copied in and out, compared by content
public record ThrownEvent(long invocationId, int eventId, byte[] qualifier)
{
    public ThrownEvent
    {
        qualifier = qualifier == null ? new byte[0] : qualifier.clone();
    }

    @Override
    public byte[] qualifier()
    {
        return this.qualifier.clone();
    }

    @Override
    public boolean equals(Object o)
    {
        return o instanceof ThrownEvent e && this.invocationId == e.invocationId && this.eventId == e.eventId
               && java.util.Arrays.equals(this.qualifier, e.qualifier);
    }

    @Override
    public int hashCode()
    {
        return Long.hashCode(this.invocationId) * 31 + this.eventId * 17 + java.util.Arrays.hashCode(this.qualifier);
    }

    @Override
    public String toString()
    {
        return "ThrownEvent[" + this.invocationId + ", event " + this.eventId + ", " + this.qualifier.length
               + " octets]";
    }
}
