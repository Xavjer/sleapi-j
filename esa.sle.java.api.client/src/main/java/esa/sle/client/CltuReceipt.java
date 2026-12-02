package esa.sle.client;

/**
 * The provider accepted a CLTU for radiation.
 *
 * @param cltuId the identification the client gave it; {@link CltuEvent}s refer to it
 * @param bufferAvailable octets left in the provider's CLTU buffer
 */
public record CltuReceipt(long cltuId, long bufferAvailable)
{
}
