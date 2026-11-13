package client;

import javax.crypto.SecretKey;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Holds the per-contact unidirectional protocol state sigma_AB = (K_AB, idx_AB, tag_AB).
 *
 * Alice (sender) and Bob (receiver) start with identical copies via setup_AB
 * and advance their states identically with each sent/received message.
 */
public class ChannelState {
    private SecretKey key;
    private int index;
    private byte[] tag;

    public ChannelState(SecretKey key, int index, byte[] tag) {
        this.key = key;
        this.index = index;
        this.tag = tag.clone();
    }

    /**
     * Generates a fresh random initial state (K_AB, idx_AB, tag_AB) for setup_AB.
     */
    public static ChannelState createInitial(int boardSize) {
        SecretKey initialKey = CryptoUtils.generateKey();
        int initialIndex = CryptoUtils.randomIndex(boardSize);
        byte[] initialTag = CryptoUtils.randomTag();
        return new ChannelState(initialKey, initialIndex, initialTag);
    }

    /**
     * Updates the state after a send or successful receive and erases the old tag.
     */
    public void advance(SecretKey nextKey, int nextIndex, byte[] nextTag) {
        Arrays.fill(this.tag, (byte) 0);
        this.key = nextKey;
        this.index = nextIndex;
        this.tag = nextTag.clone();
    }

    public SecretKey getKey() {
        return key;
    }

    public int getIndex() {
        return index;
    }

    public byte[] getTag() {
        return tag.clone();
    }

    /**
     * Encodes the current state as a Base64 setup token so Alice and Bob can
     * exchange initial contact info out-of-band (e.g., QR code / phone bump).
     */
    public String toSetupToken() {
        byte[] keyBytes = key.getEncoded();
        ByteBuffer buffer = ByteBuffer.allocate(Integer.BYTES + Integer.BYTES + keyBytes.length + Integer.BYTES + tag.length);
        buffer.putInt(index);
        buffer.putInt(keyBytes.length);
        buffer.put(keyBytes);
        buffer.putInt(tag.length);
        buffer.put(tag);
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /**
     * Decodes a Base64 setup token created by toSetupToken().
     */
    public static ChannelState fromSetupToken(String token) {
        byte[] raw = Base64.getDecoder().decode(token.trim());
        ByteBuffer buffer = ByteBuffer.wrap(raw);
        int idx = buffer.getInt();
        int keyLen = buffer.getInt();
        byte[] keyBytes = new byte[keyLen];
        buffer.get(keyBytes);
        int tagLen = buffer.getInt();
        byte[] tagBytes = new byte[tagLen];
        buffer.get(tagBytes);
        return new ChannelState(CryptoUtils.keyFromBytes(keyBytes), idx, tagBytes);
    }

    @Override
    public String toString() {
        String tagPrefix = HexFormat.of().formatHex(tag, 0, Math.min(4, tag.length));
        return String.format("ChannelState[idx=%d, tag=%s...]", index, tagPrefix);
    }
}
