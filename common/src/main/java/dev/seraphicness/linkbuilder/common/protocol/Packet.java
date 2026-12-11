package dev.seraphicness.linkbuilder.common.protocol;

import dev.seraphicness.linkbuilder.common.codec.ByteWriter;

/** One message on the LinkBuilder channel. Ids 0-63 are serverbound, 64-127 clientbound. */
public sealed interface Packet permits C2S, S2C {

    int id();

    void write(ByteWriter w);
}
