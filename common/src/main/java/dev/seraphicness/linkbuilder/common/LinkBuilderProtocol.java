package dev.seraphicness.linkbuilder.common;

/** Wire-level constants shared by the Paper plugin and the Fabric mod. */
public final class LinkBuilderProtocol {

    public static final String NAMESPACE = "linkbuilder";
    public static final String CHANNEL_PATH = "main";
    /** Plugin-message channel name, {@code namespace:path}. */
    public static final String CHANNEL = NAMESPACE + ":" + CHANNEL_PATH;

    /**
     * Bumped whenever a packet layout changes. The server refuses a client on a different
     * version instead of letting the two misread each other's bytes.
     */
    public static final int PROTOCOL_VERSION = 4;

    /** Serverbound custom payloads are capped by vanilla at 32 KiB. */
    public static final int MAX_SERVERBOUND_BYTES = 32_767;
    /** Clientbound custom payloads are capped by vanilla at 1 MiB; stay well under it. */
    public static final int MAX_CLIENTBOUND_BYTES = 1_000_000;

    /** How many palette entries go in one {@code RegistryChunk}. */
    public static final int REGISTRY_CHUNK_SIZE = 256;

    private LinkBuilderProtocol() {
    }
}
