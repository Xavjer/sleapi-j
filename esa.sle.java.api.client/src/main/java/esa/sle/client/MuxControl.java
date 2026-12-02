package esa.sle.client;

import java.util.List;

/** How FSP multiplexes MAP or virtual channels. */
public sealed interface MuxControl
{
    /** First in, first out. */
    record Fifo() implements MuxControl
    {
    }

    /** Highest priority first. */
    record AbsolutePriority(List<Priority> priorities) implements MuxControl
    {
        public AbsolutePriority
        {
            priorities = List.copyOf(priorities);
        }
    }

    /**
     * The priority of one channel.
     *
     * @param channel the MAP or virtual channel
     */
    record Priority(int channel, int priority)
    {
    }

    /** Round robin over the channels in this order; a channel may occur several times. */
    record PollingVector(List<Integer> channels) implements MuxControl
    {
        public PollingVector
        {
            channels = List.copyOf(channels);
        }
    }
}
