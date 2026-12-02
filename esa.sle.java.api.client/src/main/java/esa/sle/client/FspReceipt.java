package esa.sle.client;

/**
 * The provider accepted a packet.
 *
 * @param packetId the identification the client gave it; {@link FspEvent}s refer to it
 * @param bufferAvailable octets left in the provider's packet buffer
 */
public record FspReceipt(long packetId, long bufferAvailable)
{
}
