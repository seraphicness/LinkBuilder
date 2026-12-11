package dev.seraphicness.linkbuilder.common.codec;

/** Malformed or oversized wire data. Always recoverable: drop the packet, keep the session. */
public final class CodecException extends Exception {
    public CodecException(String message) {
        super(message);
    }
}
