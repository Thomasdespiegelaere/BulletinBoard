package client;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Cryptographic primitives using standard Java JCA/JCE:
 * - Authenticated Encryption {[m]}_AB / open_AB(c) via AES-256-GCM
 * - Key Derivation Function KDF(K) via HMAC-SHA256
 * - Public hash function B(tag) via SHA-256
 * - Unambiguous payload concatenation m || idx' || tag'
 */
public final class CryptoUtils {
    public static final int KEY_BITS = 256;
    public static final int TAG_BYTES = 32;
    public static final int FIXED_PAYLOAD_BYTES = 1024;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final String CIPHER_ALGORITHM = "AES/GCM/NoPadding";
    private static final String KEY_ALGORITHM = "AES";
    private static final String KDF_ALGORITHM = "HmacSHA256";
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final byte[] KDF_INFO = "BulletinBoard-KDF-NextKey".getBytes(StandardCharsets.UTF_8);

    private static final SecureRandom RANDOM = new SecureRandom();

    private CryptoUtils() {
    }

    /**
     * Generates a fresh 256-bit symmetric key for setup_AB.
     */
    public static SecretKey generateKey() {
        try {
            KeyGenerator keyGen = KeyGenerator.getInstance(KEY_ALGORITHM);
            keyGen.init(KEY_BITS, RANDOM);
            return keyGen.generateKey();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing key generator: " + KEY_ALGORITHM, e);
        }
    }

    /**
     * Reconstructs an AES SecretKey from raw key bytes.
     */
    public static SecretKey keyFromBytes(byte[] keyBytes) {
        return new SecretKeySpec(keyBytes, KEY_ALGORITHM);
    }

    /**
     * Picks a uniformly random cell index in {0, ..., boardSize - 1}.
     */
    public static int randomIndex(int boardSize) {
        return RANDOM.nextInt(boardSize);
    }

    /**
     * Picks a uniformly random tag in T (256 bits).
     */
    public static byte[] randomTag() {
        byte[] tag = new byte[TAG_BYTES];
        RANDOM.nextBytes(tag);
        return tag;
    }

    /**
     * Authenticated Encryption: {[plaintext]}_AB using AES-GCM.
     * Output format: [12-byte random IV || ciphertext + 16-byte GCM tag].
     */
    public static byte[] encrypt(SecretKey key, byte[] plaintext) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);

            ByteBuffer buffer = ByteBuffer.allocate(iv.length + ciphertext.length);
            buffer.put(iv);
            buffer.put(ciphertext);
            return buffer.array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /**
     * Authenticated Decryption: open_AB(ciphertext) using AES-GCM.
     * Returns null (bottom) if authentication fails or the ciphertext is malformed.
     */
    public static byte[] decrypt(SecretKey key, byte[] encryptedData) {
        if (encryptedData == null || encryptedData.length <= GCM_IV_BYTES) {
            return null;
        }
        try {
            byte[] iv = Arrays.copyOfRange(encryptedData, 0, GCM_IV_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(encryptedData, GCM_IV_BYTES, encryptedData.length);

            Cipher cipher = Cipher.getInstance(CIPHER_ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (AEADBadTagException e) {
            // Wrong key or tampered ciphertext -> return bottom (null)
            return null;
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /**
     * One-way Key Derivation Function KDF(K) using HMAC-SHA256.
     * Provides forward security: old keys cannot be recovered from KDF(K).
     */
    public static SecretKey kdf(SecretKey currentKey) {
        try {
            Mac mac = Mac.getInstance(KDF_ALGORITHM);
            mac.init(currentKey);
            byte[] nextKeyBytes = mac.doFinal(KDF_INFO);
            return new SecretKeySpec(nextKeyBytes, KEY_ALGORITHM);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("KDF failed", e);
        }
    }

    /**
     * Public cryptographic hash function B(tag) using SHA-256.
     */
    public static byte[] hash(byte[] tag) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            return digest.digest(tag);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing hash algorithm: " + HASH_ALGORITHM, e);
        }
    }

    /**
     * Generates a random SHA-256 hex hash to identify a group chat.
     */
    public static String generateGroupId() {
        return HexFormat.of().formatHex(hash(randomTag()));
    }

    /**
     * Unambiguously encodes (timestamp || groupId || m || idx' || tag') into a fixed-size
     * byte array of {@link #FIXED_PAYLOAD_BYTES} bytes, padded with cryptographically random bytes.
     * Because the plaintext always has the exact same length, the resulting AES-GCM ciphertext
     * stored on the bulletin board server is also constant-size and leaks no message length info.
     *
     * Format: [8B timestamp][4B idx'][4B tagLen][tag'][4B groupIdLen][groupId][4B msgLen][message][random padding].
     */
    public static byte[] packPayload(byte[] message, int nextIndex, byte[] nextTag, long timestamp, String groupId) {
        byte[] groupBytes = (groupId == null ? "" : groupId).getBytes(StandardCharsets.UTF_8);
        int headerAndDataSize = Long.BYTES + Integer.BYTES * 4 + nextTag.length + groupBytes.length + message.length;
        if (headerAndDataSize > FIXED_PAYLOAD_BYTES) {
            int maxMessageBytes = FIXED_PAYLOAD_BYTES - (headerAndDataSize - message.length);
            throw new IllegalArgumentException(
                    "Message too large for fixed payload size (" + message.length + " > " + maxMessageBytes + " bytes)");
        }

        byte[] padded = new byte[FIXED_PAYLOAD_BYTES];
        RANDOM.nextBytes(padded);

        ByteBuffer buffer = ByteBuffer.wrap(padded);
        buffer.putLong(timestamp);
        buffer.putInt(nextIndex);
        buffer.putInt(nextTag.length);
        buffer.put(nextTag);
        buffer.putInt(groupBytes.length);
        buffer.put(groupBytes);
        buffer.putInt(message.length);
        buffer.put(message);
        return padded;
    }

    /**
     * Unpacks (timestamp || groupId || m || idx' || tag') from fixed-size padded bytes
     * produced by {@link #packPayload}. Trailing random padding bytes are ignored.
     * Returns null if malformed.
     */
    public static Payload unpackPayload(byte[] data) {
        if (data == null || data.length != FIXED_PAYLOAD_BYTES) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        long timestamp = buffer.getLong();
        int nextIndex = buffer.getInt();
        int tagLength = buffer.getInt();
        if (tagLength < 0 || tagLength > buffer.remaining() - Integer.BYTES * 2) {
            return null;
        }
        byte[] nextTag = new byte[tagLength];
        buffer.get(nextTag);
        int groupLength = buffer.getInt();
        if (groupLength < 0 || groupLength > buffer.remaining() - Integer.BYTES) {
            return null;
        }
        byte[] groupBytes = new byte[groupLength];
        buffer.get(groupBytes);
        int messageLength = buffer.getInt();
        if (messageLength < 0 || messageLength > buffer.remaining()) {
            return null;
        }
        byte[] message = new byte[messageLength];
        buffer.get(message);
        return new Payload(timestamp, new String(groupBytes, StandardCharsets.UTF_8), message, nextIndex, nextTag);
    }

    public record Payload(long timestamp, String groupId, byte[] message, int nextIndex, byte[] nextTag) {
    }
}
